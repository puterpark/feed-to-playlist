package us.puter.feedtoplaylist.youtube;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import us.puter.feedtoplaylist.global.exception.GoogleApiException;
import us.puter.feedtoplaylist.youtube.model.PlaylistItem;
import us.puter.feedtoplaylist.youtube.model.SubscribedChannel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * YouTube Data API v3. (쿼터: list = 1, playlistItems.insert / playlists.insert = 50)
 */
@Component
@RequiredArgsConstructor
public class YouTubeClient {

    private static final String BASE = "https://www.googleapis.com/youtube/v3";

    private final RestClient restClient;

    /**
     * 구독 중인 전체 채널 목록 조회
     * @param accessToken 유효한 Google access token
     * @return 구독 채널 목록
     */
    public List<SubscribedChannel> listSubscriptions(String accessToken) {
        List<SubscribedChannel> result = new ArrayList<>();
        String pageToken = null;

        do {
            JsonNode body = getPage(accessToken, "/subscriptions", Map.of("part", "snippet", "mine", "true"), pageToken);
            for (JsonNode item : body.path("items")) {
                JsonNode snippet = item.path("snippet");
                String channelId = snippet.path("resourceId").path("channelId").asText(null);
                if (channelId != null) {
                    result.add(new SubscribedChannel(channelId, snippet.path("title").asText("")));
                }
            }
            pageToken = body.path("nextPageToken").asText(null);
        } while (pageToken != null);

        return result;
    }

    /**
     * 제목이 일치하는 내 재생목록 ID 조회
     * @param accessToken 유효한 Google access token
     * @param title 검색할 재생목록 제목
     * @return 일치하는 재생목록 ID (없으면 empty)
     */
    public Optional<String> findPlaylistIdByTitle(String accessToken, String title) {
        String pageToken = null;

        do {
            JsonNode body = getPage(accessToken, "/playlists", Map.of("part", "snippet", "mine", "true"), pageToken);
            for (JsonNode item : body.path("items")) {
                if (title.equals(item.path("snippet").path("title").asText())) {
                    return Optional.of(item.path("id").asText());
                }
            }
            pageToken = body.path("nextPageToken").asText(null);
        } while (pageToken != null);

        return Optional.empty();
    }

    /**
     * 지정한 제목의 비공개 재생목록 신규 생성
     * @param accessToken 유효한 Google access token
     * @param title 생성할 재생목록 제목
     * @return 생성된 재생목록 ID
     */
    public String createPlaylist(String accessToken, String title) {
        Map<String, Object> request = Map.of(
                "snippet", Map.of("title", title, "description", "feed-to-playlist 가 구독 채널의 새 영상을 자동으로 추가합니다."),
                "status", Map.of("privacyStatus", "private")
        );

        JsonNode body = call(() -> restClient.post()
                .uri(BASE + "/playlists?part=snippet,status")
                .headers(h -> h.setBearerAuth(accessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class));

        return body.path("id").asText();
    }

    /**
     * 재생목록 끝에 영상 추가
     * @param accessToken 유효한 Google access token
     * @param playlistId 대상 재생목록 ID
     * @param videoId 추가할 YouTube 영상 ID
     */
    public void addVideo(String accessToken, String playlistId, String videoId) {
        Map<String, Object> request = Map.of(
                "snippet", Map.of(
                        "playlistId", playlistId,
                        "resourceId", Map.of("kind", "youtube#video", "videoId", videoId)
                )
        );

        call(() -> restClient.post()
                .uri(BASE + "/playlistItems?part=snippet")
                .headers(h -> h.setBearerAuth(accessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class));
    }

    /**
     * liveStreamingDetails 가 있는 영상(라이브·프리미어)의 방송 상태 조회 (쿼터: 50개당 1)
     * @param accessToken 유효한 Google access token
     * @param videoIds 조회할 YouTube 영상 ID 목록
     * @return 영상 ID → liveBroadcastContent("upcoming"|"live"|"none") 맵
     */
    public Map<String, String> findLiveBroadcastContents(String accessToken, Collection<String> videoIds) {
        Map<String, String> result = new HashMap<>();
        List<String> ids = new ArrayList<>(videoIds);

        for (int from = 0; from < ids.size(); from += 50) {
            String joined = String.join(",", ids.subList(from, Math.min(from + 50, ids.size())));
            JsonNode body = call(() -> restClient.get()
                    .uri(BASE + "/videos?part=liveStreamingDetails,snippet&id={ids}&maxResults=50", joined)
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(JsonNode.class));
            for (JsonNode item : body.path("items")) {
                if (item.has("liveStreamingDetails")) {
                    String videoId = item.path("id").asText();
                    String broadcastContent = item.path("snippet").path("liveBroadcastContent").asText("none");
                    result.put(videoId, broadcastContent);
                }
            }
        }

        return result;
    }

    /**
     * 재생목록의 전체 항목 조회 (쿼터: 페이지당 1)
     * @param accessToken 유효한 Google access token
     * @param playlistId 대상 재생목록 ID
     * @return 재생목록 항목 목록
     */
    public List<PlaylistItem> listPlaylistItems(String accessToken, String playlistId) {
        List<PlaylistItem> result = new ArrayList<>();
        String pageToken = null;

        do {
            JsonNode body = getPage(accessToken, "/playlistItems", Map.of("part", "snippet", "playlistId", playlistId), pageToken);
            for (JsonNode item : body.path("items")) {
                JsonNode snippet = item.path("snippet");
                String videoId = snippet.path("resourceId").path("videoId").asText(null);
                if (videoId != null) {
                    result.add(new PlaylistItem(item.path("id").asText(), videoId, snippet.path("title").asText("")));
                }
            }
            pageToken = body.path("nextPageToken").asText(null);
        } while (pageToken != null);

        return result;
    }

    /**
     * 조회 가능한 영상 ID만 추려 반환 (삭제/비공개 영상은 응답에서 빠진다. 회원 우선 공개 등은 조회된다.) (쿼터: 50개당 1)
     * @param accessToken 유효한 Google access token
     * @param videoIds 확인할 YouTube 영상 ID 목록
     * @return 조회된(접근 가능한) 영상 ID 집합
     */
    public Set<String> findExistingVideoIds(String accessToken, Collection<String> videoIds) {
        Set<String> result = new HashSet<>();
        List<String> ids = new ArrayList<>(videoIds);

        for (int from = 0; from < ids.size(); from += 50) {
            String joined = String.join(",", ids.subList(from, Math.min(from + 50, ids.size())));
            JsonNode body = call(() -> restClient.get()
                    .uri(BASE + "/videos?part=id&id={ids}&maxResults=50", joined)
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(JsonNode.class));
            for (JsonNode item : body.path("items")) {
                result.add(item.path("id").asText());
            }
        }

        return result;
    }

    /**
     * 재생목록 항목 삭제 (쿼터: 50)
     * @param accessToken 유효한 Google access token
     * @param playlistItemId 삭제할 재생목록 항목 ID (영상 ID 아님)
     */
    public void removePlaylistItem(String accessToken, String playlistItemId) {
        call(() -> {
            restClient.delete()
                    .uri(BASE + "/playlistItems?id={id}", playlistItemId)
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .toBodilessEntity();
            return null;
        });
    }

    /**
     * 페이지네이션 YouTube Data API GET 엔드포인트 단일 페이지 조회
     * @param accessToken 유효한 Google access token
     * @param path API 경로 (예: /subscriptions)
     * @param params 추가 쿼리 파라미터
     * @param pageToken 다음 페이지 토큰 (첫 페이지는 null)
     * @return 응답 JSON 노드
     */
    private JsonNode getPage(String accessToken, String path, Map<String, String> params, String pageToken) {
        return call(() -> restClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.scheme("https").host("www.googleapis.com").path("/youtube/v3" + path);
                    params.forEach(uriBuilder::queryParam);
                    uriBuilder.queryParam("maxResults", 50);
                    if (pageToken != null) {
                        uriBuilder.queryParam("pageToken", pageToken);
                    }
                    return uriBuilder.build();
                })
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve()
                .body(JsonNode.class));
    }

    /**
     * YouTube API 요청 실행 및 HTTP 오류의 GoogleApiException 변환
     * @param request 실행할 HTTP 요청 공급자
     * @return 응답 JSON 노드
     */
    private JsonNode call(Supplier<JsonNode> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            throw GoogleApiException.from(e);
        }
    }
}
