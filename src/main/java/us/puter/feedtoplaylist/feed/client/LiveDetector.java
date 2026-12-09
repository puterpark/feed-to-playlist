package us.puter.feedtoplaylist.feed.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * YouTube Data API 의 liveStreamingDetails 는 실제 라이브뿐 아니라 프리미어(최초 공개)에도 붙는다.
 * watch 페이지의 "isLiveContent":true 여부로 실제 라이브 방송과 프리미어를 구분한다.
 * 판별에 실패하면 라이브가 아닌 것으로 취급(fail-open)해 영상이 누락되지 않게 한다.
 */
@Component
@Slf4j
public class LiveDetector {

    private static final String LIVE_CONTENT_MARKER = "\"isLiveContent\":true";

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
            return response.statusCode() == 200 && response.body().contains(LIVE_CONTENT_MARKER);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.warn("라이브 판별 실패: videoId[{}] - {}", videoId, e.toString());
            return false;
        }
    }
}
