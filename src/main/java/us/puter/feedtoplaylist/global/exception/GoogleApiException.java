package us.puter.feedtoplaylist.global.exception;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import org.springframework.web.client.RestClientResponseException;

import java.util.Set;

/**
 * Google OAuth / YouTube Data API 호출 실패.
 * OAuth 에러({"error":"invalid_grant"})와 YouTube 에러({"error":{"errors":[{"reason":"..."}]}}) 형식을 모두 처리한다.
 */
@Getter
public class GoogleApiException extends RuntimeException {

    private static final Set<String> QUOTA_REASONS = Set.of("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded");

    private final int status;
    private final String reason;

    public GoogleApiException(int status, String reason, String message, Throwable cause) {
        super("[" + status + "/" + reason + "] " + message, cause);
        this.status = status;
        this.reason = reason;
    }

    /**
     * RestClientResponseException 응답 본문 파싱 및 GoogleApiException 변환
     * @param e Spring HTTP 클라이언트 오류 예외
     * @return 변환된 GoogleApiException
     */
    public static GoogleApiException from(RestClientResponseException e) {
        String reason = null;
        String message = e.getMessage();

        try {
            JsonNode body = e.getResponseBodyAs(JsonNode.class);
            if (body != null) {
                JsonNode error = body.path("error");
                if (error.isTextual()) {
                    reason = error.asText();
                    message = body.path("error_description").asText(message);
                } else if (error.isObject()) {
                    reason = error.path("errors").path(0).path("reason").asText(null);
                    message = error.path("message").asText(message);
                }
            }
        } catch (Exception ignored) {
            // 본문 파싱 실패 시 상태 코드만 사용
        }

        return new GoogleApiException(e.getStatusCode().value(), reason, message, e);
    }

    /**
     * refresh token 폐기/만료 여부 확인 (사용자가 권한 철회 등)
     * @return invalid_grant 오류 여부
     */
    public boolean isInvalidGrant() {
        return "invalid_grant".equals(reason);
    }

    /**
     * YouTube API 일일/초당 쿼터 초과 여부 확인
     * @return 쿼터 초과 오류 여부
     */
    public boolean isQuotaExceeded() {
        return reason != null && QUOTA_REASONS.contains(reason);
    }

    /**
     * access token 만료·무효 등 인증 오류(401) 여부 확인
     * @return 인증 오류 여부
     */
    public boolean isAuthError() {
        return status == 401;
    }

    /**
     * 재생목록 내 동일 영상 중복 여부 확인 (409/videoAlreadyInPlaylist)
     * @return 중복 오류 여부
     */
    public boolean isDuplicate() {
        return status == 409 || "videoAlreadyInPlaylist".equals(reason);
    }

    /**
     * 영상 미존재 또는 접근 불가 여부 확인 (비공개·삭제·회원 우선 공개 등, 404/videoNotFound)
     * @return 영상 접근 불가 오류 여부
     */
    public boolean isVideoNotFound() {
        return "videoNotFound".equals(reason) || (status == 404 && !isPlaylistNotFound());
    }

    /**
     * 대상 재생목록 삭제·미존재 여부 확인 (playlistNotFound)
     * @return 재생목록 미존재 오류 여부
     */
    public boolean isPlaylistNotFound() {
        return "playlistNotFound".equals(reason);
    }

    /**
     * 재생목록 최대 영상 수(5000개) 초과 여부 확인
     * @return 재생목록 가득 참 오류 여부
     */
    public boolean isPlaylistFull() {
        return "playlistContainsMaximumNumberOfVideos".equals(reason);
    }
}
