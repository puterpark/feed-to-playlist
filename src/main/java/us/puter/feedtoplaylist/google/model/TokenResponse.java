package us.puter.feedtoplaylist.google.model;

/**
 * Google OAuth 토큰 교환 결과
 * @param accessToken  발급된 access token
 * @param refreshToken 발급된 refresh token (재동의가 아니면 null)
 */
public record TokenResponse(
        String accessToken,
        String refreshToken
) {

}
