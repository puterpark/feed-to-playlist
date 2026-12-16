package us.puter.feedtoplaylist.feed.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YouTube Data API 의 liveStreamingDetails 는 실제 라이브뿐 아니라 프리미어(최초 공개)에도 붙는다.
 * watch 페이지의 "isLiveContent":true 여부로 실제 라이브 방송과 프리미어를 구분한다.
 * 판별에 실패하면 라이브가 아닌 것으로 취급(fail-open)해 영상이 누락되지 않게 한다.
 */
@Component
@Slf4j
public class LiveDetector {

    private static final String LIVE_CONTENT_MARKER = "\"isLiveContent\":true";
    private static final Pattern PLAYABILITY_STATUS =
            Pattern.compile("\"playabilityStatus\":\\{\"status\":\"([A-Z_]+)\"");

    private final HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /**
     * watch 페이지의 "isLiveContent":true 포함 여부로 실제 라이브 방송 판별
     * @param videoId YouTube 영상 ID
     * @return 실제 라이브 방송 여부 (실패 시 false)
     */
    public boolean isLiveContent(String videoId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://www.youtube.com/watch?v=" + videoId))
                    .GET()
                    .timeout(Duration.ofSeconds(10))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            boolean live = response.statusCode() == 200 && response.body().contains(LIVE_CONTENT_MARKER);
            if (!live) {
                // 봇 확인·로그인 요구 페이지는 예외 없이 false 가 되므로 근거를 남긴다.
                Matcher playability = PLAYABILITY_STATUS.matcher(response.body());
                log.info("라이브 아님으로 판별: videoId[{}] HTTP[{}] playabilityStatus[{}] url[{}]", videoId,
                        response.statusCode(), playability.find() ? playability.group(1) : "없음", response.uri());
            }
            return live;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("라이브 판별 실패: videoId[{}] - {}", videoId, e.toString());
            return false;
        }
    }
}
