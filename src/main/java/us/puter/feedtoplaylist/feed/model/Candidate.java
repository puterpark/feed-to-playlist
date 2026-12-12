package us.puter.feedtoplaylist.feed.model;

/**
 * 재생목록 추가 후보 영상
 * @param channelId 영상이 속한 채널 ID
 * @param entry     RSS 피드 항목
 */
public record Candidate(
        String channelId,
        FeedEntry entry
) {

}
