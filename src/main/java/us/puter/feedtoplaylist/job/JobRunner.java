package us.puter.feedtoplaylist.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import us.puter.feedtoplaylist.feed.job.PollFeedJob;

@Profile("job")
@Component
@RequiredArgsConstructor
@Slf4j
public class JobRunner implements CommandLineRunner {

    private final PollFeedJob pollFeedJob;

    /**
     * 첫 번째 커맨드라인 인자(잡 이름)에 해당하는 배치 작업 1회 실행
     * @param args 커맨드라인 인자 (첫 번째 인자: 실행할 잡 이름)
     * @throws Exception 배치 실행 중 예외 발생 시
     */
    @Override
    public void run(String... args) throws Exception {
        String jobName = args.length > 0 ? args[0] : "";
        long start = System.currentTimeMillis();

        log.info("\n==========================================\n  JOB START : {}\n==========================================", jobName);

        if ("pollFeedJob".equals(jobName)) {
            pollFeedJob.execute();
        }

        long elapsed = System.currentTimeMillis() - start;
        log.info("\n==========================================\n  JOB END   : {} ({}ms)\n==========================================", jobName, elapsed);
    }

}
