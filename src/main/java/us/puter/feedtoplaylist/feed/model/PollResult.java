package us.puter.feedtoplaylist.feed.model;

import lombok.Builder;

/**
 * 폴링 처리 결과 요약
 * @param added             재생목록에 추가한 영상 수
 * @param skipped           건너뛴 영상 수
 * @param failed            처리하지 못해 다음 실행으로 넘긴 영상 수
 * @param baselinedChannels 기준을 설정한 신규 구독 채널 수
 * @param removed           재생목록에서 제거한 삭제/비공개 영상 수
 */
@Builder(toBuilder = true)
public record PollResult(
        int added,
        int skipped,
        int failed,
        int baselinedChannels,
        int removed
) {

    public static final PollResult EMPTY = PollResult.builder().build();

    /**
     * 두 폴링 결과 합산
     * @param o 합산할 다른 폴링 결과
     * @return 항목별로 합산된 새 PollResult
     */
    public PollResult plus(PollResult o) {
        return PollResult.builder()
                .added(added + o.added)
                .skipped(skipped + o.skipped)
                .failed(failed + o.failed)
                .baselinedChannels(baselinedChannels + o.baselinedChannels)
                .removed(removed + o.removed)
                .build();
    }
}
