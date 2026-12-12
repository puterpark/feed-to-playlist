package us.puter.feedtoplaylist.feed.service;

import generated.jooq.obj.tables.pojos.Account;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import us.puter.feedtoplaylist.global.exception.GoogleApiException;
import us.puter.feedtoplaylist.global.properties.PollProperties;
import us.puter.feedtoplaylist.youtube.YouTubeClient;
import us.puter.feedtoplaylist.youtube.model.PlaylistItem;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 재생목록에 남은 삭제/비공개 영상 정리.
 * 마지막 실행 시각은 메모리에만 보관하므로 재시작 후 첫 폴링에서 1회 실행된다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlaylistCleanupService {

    /**
     * 조회 결과가 이 개수를 넘는데 접근 가능한 영상이 하나도 없으면 API 이상으로 보고 삭제하지 않는다.
     */
    private static final int ANOMALY_THRESHOLD = 5;

    private final YouTubeClient youTubeClient;
    private final PollProperties properties;

    private final Map<UUID, Instant> lastCleanedAt = new ConcurrentHashMap<>();

    /**
     * 정리 주기가 도래했으면 재생목록의 삭제/비공개 영상 제거. 실패해도 예외를 던지지 않고 다음 주기에 재시도한다.
     * @param account 대상 계정
     * @param accessToken 유효한 Google access token
     * @param playlistId 대상 재생목록 ID
     * @return 제거한 영상 수 (옵션이 꺼져 있거나 주기 전이면 0)
     */
    public int cleanupIfDue(Account account, String accessToken, String playlistId) {
        if (!properties.cleanupUnavailable() || !isDue(account.id())) {
            return 0;
        }
        // 실패 시 매 폴링마다 재시도하지 않도록 시도 시점에 기록한다.
        lastCleanedAt.put(account.id(), Instant.now());

        String email = account.email();
        int removed = 0;

        try {
            List<PlaylistItem> items = youTubeClient.listPlaylistItems(accessToken, playlistId);
            if (items.isEmpty()) {
                return 0;
            }

            Set<String> existing = youTubeClient.findExistingVideoIds(accessToken, items.stream().map(PlaylistItem::videoId).toList());
            if (existing.isEmpty() && items.size() > ANOMALY_THRESHOLD) {
                log.warn("[{}] 재생목록 항목 {}개가 모두 접근 불가로 조회되어 정리를 건너뜁니다.", email, items.size());
                return 0;
            }

            for (PlaylistItem item : items) {
                if (existing.contains(item.videoId())) {
                    continue;
                }
                try {
                    youTubeClient.removePlaylistItem(accessToken, item.itemId());
                    removed++;
                    log.info("[{}] 재생목록에서 제거(삭제/비공개): {} ({})", email, item.title(), item.videoId());
                } catch (GoogleApiException e) {
                    if (e.isQuotaExceeded() || e.isAuthError() || e.isPlaylistNotFound()) {
                        throw e;
                    }
                    log.warn("[{}] 재생목록 항목 제거 실패: {} - {}", email, item.videoId(), e.getMessage());
                }
            }
        } catch (GoogleApiException e) {
            log.warn("[{}] 재생목록 정리 중단(다음 주기에 재시도): {}", email, e.getMessage());
        } catch (ResourceAccessException e) {
            log.warn("[{}] 재생목록 정리 중 네트워크 오류(다음 주기에 재시도): {}", email, e.getMessage());
        }

        return removed;
    }

    /**
     * 정리 주기 도래 여부 확인
     * @param accountId 대상 계정 ID
     * @return 한 번도 실행하지 않았거나 정리 주기가 지났는지 여부
     */
    private boolean isDue(UUID accountId) {
        Instant last = lastCleanedAt.get(accountId);
        return last == null || last.plus(properties.cleanupInterval()).isBefore(Instant.now());
    }
}
