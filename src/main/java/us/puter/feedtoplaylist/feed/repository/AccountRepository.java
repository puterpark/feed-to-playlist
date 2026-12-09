package us.puter.feedtoplaylist.feed.repository;

import generated.jooq.obj.tables.daos.AccountDao;
import generated.jooq.obj.tables.pojos.Account;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;
import us.puter.feedtoplaylist.global.util.UuidUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static generated.jooq.obj.Tables.ACCOUNT;

@Repository
public class AccountRepository extends AccountDao {

    private final DSLContext dsl;

    public AccountRepository(DSLContext dsl) {
        super(dsl.configuration());
        this.dsl = dsl;
    }

    /**
     * 활성(ACTIVE) 상태 계정 전체 조회 (ID 순)
     * @return 활성 계정 목록
     */
    public List<Account> findActive() {
        return dsl.selectFrom(ACCOUNT)
                .where(ACCOUNT.STATUS.eq("ACTIVE"))
                .orderBy(ACCOUNT.ID)
                .fetchInto(Account.class);
    }

    /**
     * 계정 등록 또는 재연결 시 refresh token 갱신 및 ACTIVE 복구
     * @param googleSub Google 계정 고유 식별자(sub)
     * @param email Google 계정 이메일
     * @param refreshTokenEnc 암호화된 refresh token
     * @return 저장 또는 갱신된 계정 정보
     */
    public Account upsert(String googleSub, String email, String refreshTokenEnc) {
        return dsl.insertInto(ACCOUNT)
                .set(ACCOUNT.ID, UuidUtils.next())
                .set(ACCOUNT.GOOGLE_SUB, googleSub)
                .set(ACCOUNT.EMAIL, email)
                .set(ACCOUNT.REFRESH_TOKEN_ENC, refreshTokenEnc)
                .set(ACCOUNT.STATUS, "ACTIVE")
                .onConflict(ACCOUNT.GOOGLE_SUB)
                .doUpdate()
                .set(ACCOUNT.EMAIL, DSL.excluded(ACCOUNT.EMAIL))
                .set(ACCOUNT.REFRESH_TOKEN_ENC, DSL.excluded(ACCOUNT.REFRESH_TOKEN_ENC))
                .set(ACCOUNT.STATUS, "ACTIVE")
                .set(ACCOUNT.UPDATED_AT, LocalDateTime.now())
                .returning()
                .fetchSingle()
                .into(Account.class);
    }

    /**
     * 계정의 대상 재생목록 ID 갱신
     * @param id 계정 ID
     * @param playlistId 재생목록 ID (삭제 감지 시 null)
     */
    public void updatePlaylistId(UUID id, String playlistId) {
        dsl.update(ACCOUNT)
                .set(ACCOUNT.PLAYLIST_ID, playlistId)
                .set(ACCOUNT.UPDATED_AT, LocalDateTime.now())
                .where(ACCOUNT.ID.eq(id))
                .execute();
    }

    /**
     * 구독 목록 마지막 동기화 시각 갱신
     * @param id 계정 ID
     * @param at 동기화 시각
     */
    public void updateSubscriptionsSyncedAt(UUID id, Instant at) {
        dsl.update(ACCOUNT)
                .set(ACCOUNT.SUBSCRIPTIONS_SYNCED_AT, LocalDateTime.ofInstant(at, ZoneId.systemDefault()))
                .set(ACCOUNT.UPDATED_AT, LocalDateTime.now())
                .where(ACCOUNT.ID.eq(id))
                .execute();
    }

    /**
     * refresh token 이 폐기된 계정의 상태를 REVOKED 로 전환
     * @param id 계정 ID
     */
    public void markRevoked(UUID id) {
        dsl.update(ACCOUNT)
                .set(ACCOUNT.STATUS, "REVOKED")
                .set(ACCOUNT.UPDATED_AT, LocalDateTime.now())
                .where(ACCOUNT.ID.eq(id))
                .execute();
    }
}
