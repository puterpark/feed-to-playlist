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

    public enum Result { LIVE, NOT_LIVE, UNKNOWN }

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
     * @return 판별 결과 (네트워크 예외 시 NOT_LIVE, 로그인/봇 확인 등 비정상 페이지는 UNKNOWN)
     */
    public Result detect(String videoId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://www.youtube.com/watch?v=" + videoId))
                    .GET()
                    .timeout(Duration.ofSeconds(10))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200 && response.body().contains(LIVE_CONTENT_MARKER)) {
                return Result.LIVE;
            }
            Matcher playability = PLAYABILITY_STATUS.matcher(response.body());
            String status = playability.find() ? playability.group(1) : "없음";
            // 봇 확인·로그인 요구 페이지에는 표식이 없으므로 정상(OK) 페이지일 때만 라이브 아님으로 확정한다.
            boolean normal = response.statusCode() == 200 && "OK".equals(status);
            log.info("라이브 {}으로 판별: videoId[{}] HTTP[{}] playabilityStatus[{}] url[{}]",
                    normal ? "아님" : "판별 불가", videoId, response.statusCode(), status, response.uri());
            return normal ? Result.NOT_LIVE : Result.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.NOT_LIVE;
        } catch (Exception e) {
            log.warn("라이브 판별 실패: videoId[{}] - {}", videoId, e.toString());
            return Result.NOT_LIVE;
        }
    }
}
