package us.puter.feedtoplaylist.youtube.model;

/**
 * 구독 중인 채널
 * @param channelId 채널 ID
 * @param title     채널 제목
 */
public record SubscribedChannel(
        String channelId,
        String title
) {

}
