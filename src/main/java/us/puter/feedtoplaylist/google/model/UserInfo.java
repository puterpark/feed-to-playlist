package us.puter.feedtoplaylist.google.model;

/**
 * Google 사용자 정보
 * @param sub   Google 계정 고유 ID
 * @param email 계정 이메일
 */
public record UserInfo(
        String sub,
        String email
) {

}
