package us.puter.feedtoplaylist.youtube.model;

/**
 * 재생목록 항목
 * @param itemId  재생목록 항목 ID (삭제 시 사용, 영상 ID 아님)
 * @param videoId YouTube 영상 ID
 * @param title   영상 제목
 */
public record PlaylistItem(
        String itemId,
        String videoId,
        String title
) {

}
