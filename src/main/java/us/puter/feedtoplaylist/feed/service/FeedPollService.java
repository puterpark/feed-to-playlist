package us.puter.feedtoplaylist.feed.service;

import generated.jooq.obj.tables.pojos.Account;
import generated.jooq.obj.tables.pojos.Subscription;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import us.puter.feedtoplaylist.feed.client.LiveDetector;
import us.puter.feedtoplaylist.feed.client.Result;
import us.puter.feedtoplaylist.feed.client.RssFeedClient;
import us.puter.feedtoplaylist.feed.client.ShortsDetector;
import us.puter.feedtoplaylist.feed.model.Candidate;
import us.puter.feedtoplaylist.feed.model.FeedEntry;
import us.puter.feedtoplaylist.feed.model.PollResult;
import us.puter.feedtoplaylist.feed.repository.AccountRepository;
import us.puter.feedtoplaylist.feed.repository.SeenVideoRepository;
import us.puter.feedtoplaylist.feed.repository.SubscriptionRepository;
import us.puter.feedtoplaylist.global.exception.GoogleApiException;
import us.puter.feedtoplaylist.global.properties.PollProperties;
import us.puter.feedtoplaylist.global.util.TokenCipher;
import us.puter.feedtoplaylist.google.GoogleOAuthClient;
import us.puter.feedtoplaylist.youtube.YouTubeClient;
import us.puter.feedtoplaylist.youtube.model.SubscribedChannel;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FeedPollService {

    private final GoogleOAuthClient oauthClient;
    private final YouTubeClient youTubeClient;
    private final RssFeedClient rssFeedClient;
    private final LiveDetector liveDetector;
    private final ShortsDetector shortsDetector;
    private final AccountRepository accountRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SeenVideoRepository seenVideoRepository;
    private final TokenCipher tokenCipher;
    private final PollProperties properties;
    private final PlaylistCleanupService playlistCleanupService;

    /**
     * 계정 1회 폴링 (토큰 갱신 → 필요 시 구독 동기화 → RSS 수집 → 신규 영상 재생목록 추가)
     * @param account 폴링 대상 계정
     * @return 처리 결과 요약
     */
    public PollResult pollAccount(Account account) {
        String accessToken;
        try {
            accessToken = oauthClient.refreshAccessToken(tokenCipher.decrypt(account.refreshTokenEnc()));
        } catch (GoogleApiException e) {
            if (e.isInvalidGrant()) {
                log.warn("[{}] refresh token 이 폐기되어 계정을 비활성화합니다. 다시 로그인해야 합니다.", account.email());
                accountRepository.markRevoked(account.id());
                return PollResult.EMPTY;
            }
            throw e;
        }

        if (needsSubscriptionSync(account)) {
            syncSubscriptions(account, accessToken);
        }

        String playlistId = ensurePlaylist(account, accessToken);
        List<Subscription> subscriptions = subscriptionRepository.findByAccount(account.id());
        Map<String, List<FeedEntry>> feeds = fetchFeeds(subscriptions);

        PollResult result = process(account, accessToken, playlistId, subscriptions, feeds);
        int removed = playlistCleanupService.cleanupIfDue(account, accessToken, playlistId);
        return result.toBuilder().removed(removed).build();
    }

    /**
     * 대상 재생목록 ID 확보 (저장된 값 → 제목으로 검색 → 신규 생성)
     * @param account     대상 계정
     * @param accessToken 유효한 Google access token
     * @return 확보된 재생목록 ID
     */
    public String ensurePlaylist(Account account, String accessToken) {
        if (account.playlistId() != null) {
            return account.playlistId();
        }

        String title = properties.playlistTitle();
        String playlistId = youTubeClient.findPlaylistIdByTitle(accessToken, title)
                .orElseGet(() -> {
                    log.info("[{}] 재생목록 '{}' 이(가) 없어 새로 생성합니다.", account.email(), title);
                    return youTubeClient.createPlaylist(accessToken, title);
                });
        accountRepository.updatePlaylistId(account.id(), playlistId);
        return playlistId;
    }

    /**
     * 구독 목록 재동기화 필요 여부 확인
     * @param account 대상 계정
     * @return 동기화 주기 경과 또는 최초 동기화 여부
     */
    private boolean needsSubscriptionSync(Account account) {
        return account.subscriptionsSyncedAt() == null
                || account.subscriptionsSyncedAt().atZone(ZoneId.systemDefault()).toInstant().plus(properties.subscriptionSyncInterval())
                .isBefore(Instant.now());
    }

    /**
     * YouTube 구독 목록 조회 후 DB 동기화 및 동기화 시각 갱신
     * @param account     대상 계정
     * @param accessToken 유효한 Google access token
     */
    private void syncSubscriptions(Account account, String accessToken) {
        List<SubscribedChannel> channels = youTubeClient.listSubscriptions(accessToken);
        if (channels.isEmpty()) {
            // 일시적 응답 이상으로 전체 삭제되는 것을 방지
            log.warn("[{}] 구독 목록이 비어 있어 동기화를 건너뜁니다.", account.email());
            return;
        }
        int[] diff = subscriptionRepository.sync(account.id(), channels);
        accountRepository.updateSubscriptionsSyncedAt(account.id(), Instant.now());
        log.info("[{}] 구독 동기화: 총 {}개 (신규 {}, 해지 {})", account.email(), channels.size(), diff[0], diff[1]);
    }

    /**
     * 구독 채널별 RSS 피드 병렬 수집 (가상 스레드)
     * @param subscriptions 구독 채널 목록
     * @return 채널 ID → 피드 항목 목록 맵
     */
    private Map<String, List<FeedEntry>> fetchFeeds(List<Subscription> subscriptions) {
        Map<String, List<FeedEntry>> result = new ConcurrentHashMap<>();
        Semaphore semaphore = new Semaphore(Math.max(1, properties.rssConcurrency()));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Subscription sub : subscriptions) {
                executor.submit(() -> {
                    semaphore.acquireUninterruptibly();
                    try {
                        result.put(sub.channelId(), rssFeedClient.fetch(sub.channelId()));
                    } catch (Exception e) {
                        // 해당 채널만 건너뛰고 다음 주기에 재시도
                        log.warn("RSS 수집 실패: channel[{}] {} - {}", sub.channelId(), sub.title(), e.getMessage());
                    } finally {
                        semaphore.release();
                    }
                });
            }
        }
        return result;
    }

    /**
     * 신규 채널 기준 설정 및 새 영상 필터링(라이브·쇼츠 제외) 후 게시 시간순 재생목록 추가
     * @param account       대상 계정
     * @param accessToken   유효한 Google access token
     * @param playlistId    대상 재생목록 ID
     * @param subscriptions 구독 채널 목록
     * @param feeds         채널별 수집된 피드 맵
     * @return 처리 결과 요약
     */
    private PollResult process(Account account, String accessToken, String playlistId,
            List<Subscription> subscriptions, Map<String, List<FeedEntry>> feeds) {
        UUID accountId = account.id();
        Instant cutoff = Instant.now().minus(properties.maxAge());

        Set<String> allVideoIds = feeds.values().stream()
                .flatMap(List::stream)
                .map(FeedEntry::videoId)
                .collect(Collectors.toSet());
        Set<String> seen = seenVideoRepository.findSeen(accountId, allVideoIds);

        int baselined = 0;
        List<Candidate> candidates = new ArrayList<>();

        for (Subscription sub : subscriptions) {
            List<FeedEntry> entries = feeds.get(sub.channelId());
            if (entries == null) {
                continue;
            }

            if (!sub.baselined()) {
                // 신규 구독 채널: 기존 영상은 모두 "본 것"으로 처리해 과거 영상이 쏟아지지 않게 한다.
                seenVideoRepository.markSeen(accountId, entries.stream().map(FeedEntry::videoId).toList());
                subscriptionRepository.markBaselined(accountId, sub.channelId());
                baselined++;
                continue;
            }

            for (FeedEntry entry : entries) {
                if (!seen.contains(entry.videoId()) && entry.publishedAt().isAfter(cutoff)) {
                    candidates.add(new Candidate(sub.channelId(), entry));
                }
            }
        }

        String email = account.email();

        // 오래된 영상부터 추가해야 재생목록 순서가 게시 시간순이 된다.
        candidates.sort(Comparator.comparing(c -> c.entry().publishedAt()));

        Map<String, String> liveBroadcasts = Map.of();
        if (properties.skipLive() && !candidates.isEmpty()) {
            try {
                liveBroadcasts = youTubeClient.findLiveBroadcastContents(accessToken,
                        candidates.stream().map(c -> c.entry().videoId()).toList());
            } catch (GoogleApiException e) {
                // 판별 실패 시 라이브가 아닌 것으로 취급(fail-open)
                log.warn("[{}] 라이브 판별 실패: {}", email, e.getMessage());
            }
        }

        int added = 0;
        int skipped = 0;
        int failed = 0;

        for (int i = 0; i < candidates.size(); i++) {
            Candidate candidate = candidates.get(i);
            // 이 영상부터 중단될 때 처리하지 못하고 남는 영상 수
            int remaining = candidates.size() - i;
            String videoId = candidate.entry().videoId();
            String title = candidate.entry().title();

            String liveBroadcastContent = liveBroadcasts.get(videoId);
            if (liveBroadcastContent != null) {
                Result liveResult = liveDetector.detect(videoId);
                if (liveResult == Result.LIVE) {
                    seenVideoRepository.markSeen(accountId, List.of(videoId));
                    skipped++;
                    log.info("[{}] 건너뜀(라이브): {} ({})", email, title, videoId);
                    continue;
                }
                if (liveResult == Result.UNKNOWN) {
                    // 라이브 여부를 확인하지 못한 영상: seen 처리하지 않고 다음 실행에서 재시도한다.
                    skipped++;
                    log.info("[{}] 건너뜀(라이브 판별 불가, 다음 실행에서 재시도): {} ({}), liveBroadcastContent[{}]",
                            email, title, videoId, liveBroadcastContent);
                    continue;
                }
                if ("upcoming".equals(liveBroadcastContent)) {
                    // 최초 공개(프리미어) 예정 영상: 공개된 뒤 추가되도록 seen 처리하지 않고 다음 실행에서 재시도한다.
                    skipped++;
                    log.info("[{}] 건너뜀(최초 공개 예정, 다음 실행에서 재시도): {} ({})", email, title, videoId);
                    continue;
                }
            }

            if (properties.skipShorts() && shortsDetector.isShort(videoId)) {
                seenVideoRepository.markSeen(accountId, List.of(videoId));
                skipped++;
                log.info("[{}] 건너뜀(쇼츠): {} ({})", email, title, videoId);
                continue;
            }

            try {
                youTubeClient.addVideo(accessToken, playlistId, videoId);
                seenVideoRepository.markSeen(accountId, List.of(videoId));
                added++;
                log.info("[{}] 추가: {} ({})", email, title, videoId);
            } catch (GoogleApiException e) {
                if (e.isDuplicate()) {
                    // 이미 재생목록에 있는 영상: 처리 완료로 기록
                    seenVideoRepository.markSeen(accountId, List.of(videoId));
                    skipped++;
                    log.info("[{}] 건너뜀: {} ({}) - {}", email, title, videoId, e.getMessage());
                } else if (e.isVideoNotFound()) {
                    // 회원 우선 공개 등으로 접근할 수 없는 영상: seen 처리하지 않아 공개되면 다음 실행에서 추가된다.
                    // (삭제/비공개 영상도 포함되며, 수집 기간(maxAge)이 지나면 후보에서 자연히 제외된다.)
                    skipped++;
                    log.info("[{}] 건너뜀(다음 실행에서 재시도): {} ({}) - {}", email, title, videoId, e.getMessage());
                } else if (e.isQuotaExceeded()) {
                    log.error("[{}] YouTube API 일일 쿼터 초과. 남은 영상은 다음 실행에서 처리합니다.", email);
                    failed += remaining;
                    break;
                } else if (e.isPlaylistNotFound()) {
                    log.error("[{}] 재생목록이 삭제되었습니다. 다음 실행에서 다시 생성합니다.", email);
                    accountRepository.updatePlaylistId(accountId, null);
                    failed += remaining;
                    break;
                } else if (e.isPlaylistFull()) {
                    log.error("[{}] 재생목록이 가득 찼습니다(최대 5000개). 정리가 필요합니다.", email);
                    failed += remaining;
                    break;
                } else if (e.isAuthError()) {
                    log.error("[{}] 인증 오류. 다음 실행에서 토큰을 갱신합니다. - {}", email, e.getMessage());
                    failed += remaining;
                    break;
                } else {
                    failed++;
                    log.warn("[{}] 추가 실패(다음 실행에서 재시도): {} - {}", email, videoId, e.getMessage());
                }
            } catch (ResourceAccessException e) {
                // 타임아웃 등 일시적 네트워크 오류: 남은 영상은 다음 실행에서 재시도
                log.warn("[{}] YouTube API 네트워크 오류. 남은 영상은 다음 실행에서 처리합니다. - {}", email, e.getMessage());
                failed += remaining;
                break;
            }
        }

        return PollResult.builder()
                .added(added)
                .skipped(skipped)
                .failed(failed)
                .baselinedChannels(baselined)
                .build();
    }
}
