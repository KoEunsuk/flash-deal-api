package com.flashdeal.api.service.strategy;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.repository.CouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

@Service
@RequiredArgsConstructor
public class V5RedisLuaCouponIssueStrategy implements CouponIssueStrategy {

    private static final String KEY_PREFIX = "coupon:";
    private static final String USERS_SUFFIX = ":users";
    private static final String TOTAL_SUFFIX = ":total";
    private static final long KEY_TTL_SECONDS = Duration.ofHours(24).toSeconds();

    // 반환값: 1(당첨), -1(중복 발급), -2(수량 소진), -3(총량 캐시 미초기화)
    private static final DefaultRedisScript<Long> ISSUE_SCRIPT = createIssueScript();

    private final StringRedisTemplate stringRedisTemplate;
    private final CouponRepository couponRepository;
    private final V5RedisLuaCouponIssueWorker worker;

    private static DefaultRedisScript<Long> createIssueScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local total = tonumber(redis.call('GET', KEYS[2]))
                if not total then
                    return -3
                end
                if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then
                    return -1
                end
                if redis.call('SCARD', KEYS[1]) >= total then
                    return -2
                end
                redis.call('SADD', KEYS[1], ARGV[1])
                if redis.call('TTL', KEYS[1]) == -1 then
                    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
                end
                return 1
                """);
        script.setResultType(Long.class);
        return script;
    }

    @Override
    public String getStrategy() {
        return "v5";
    }

    @Override
    public CouponIssueResponse issue(Long couponId, Long userId) {
        String usersKey = KEY_PREFIX + couponId + USERS_SUFFIX;
        String totalKey = KEY_PREFIX + couponId + TOTAL_SUFFIX;

        Long result = executeLua(usersKey, totalKey, userId);

        // 캐시 미초기화(-3) 시 DB에서 총량을 1회 조회해 캐싱 후 재실행
        if (Long.valueOf(-3L).equals(result)) {
            Coupon coupon = couponRepository.findById(couponId)
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 쿠폰입니다. id=" + couponId));
            stringRedisTemplate.opsForValue().setIfAbsent(
                    totalKey,
                    String.valueOf(coupon.getTotalQuantity()),
                    Duration.ofSeconds(KEY_TTL_SECONDS)
            );
            result = executeLua(usersKey, totalKey, userId);
        }

        if (Long.valueOf(-1L).equals(result)) {
            throw new IllegalStateException("이미 발급받은 쿠폰입니다.");
        }
        if (Long.valueOf(-2L).equals(result)) {
            throw new IllegalStateException("쿠폰이 모두 소진되었습니다.");
        }
        if (!Long.valueOf(1L).equals(result)) {
            throw new IllegalStateException("Redis 선착순 판별에 실패했습니다. code=" + result);
        }

        try {
            return worker.persistIssuedCoupon(couponId, userId);
        } catch (RuntimeException e) {
            // DB 중복 제약(1062)이 아닌 장애로 실패한 경우에만 Redis 슬롯을 복구(보상 트랜잭션)
            if (!(e instanceof DataIntegrityViolationException)) {
                stringRedisTemplate.opsForSet().remove(usersKey, String.valueOf(userId));
            }
            throw e;
        }
    }

    private Long executeLua(String usersKey, String totalKey, Long userId) {
        return stringRedisTemplate.execute(
                ISSUE_SCRIPT,
                List.of(usersKey, totalKey),
                String.valueOf(userId),
                String.valueOf(KEY_TTL_SECONDS)
        );
    }
}