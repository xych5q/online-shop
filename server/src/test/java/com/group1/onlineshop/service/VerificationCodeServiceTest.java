package com.group1.onlineshop.service;

import com.group1.onlineshop.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 迭代 5 D5-2 / T17：验证码规则单元测试（不依赖 Spring，使用可控时钟推进 TTL）。
 */
class VerificationCodeServiceTest {

    private static final String PHONE = "13800000001";

    private MutableClock clock;
    private VerificationCodeService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-24T02:00:00Z"));
        service = new VerificationCodeService(clock);
    }

    @Test
    void 生成六位数字且默认有效期五分钟() {
        String code = service.issue(PHONE);
        assertTrue(code.matches("\\d{6}"), "验证码应为 6 位数字");
        assertEquals(300, service.ttlSeconds());
    }

    @Test
    void 错误验证码不消耗且可重试() {
        String code = service.issue(PHONE);
        String wrong = code.equals("000000") ? "000001" : "000000";

        BizException error = assertThrows(BizException.class,
                () -> service.verifyAndConsume(PHONE, wrong));
        assertEquals("验证码错误", error.getMessage());

        assertDoesNotThrow(() -> service.verifyAndConsume(PHONE, code));
    }

    @Test
    void 成功验证后立即失效() {
        String code = service.issue(PHONE);
        service.verifyAndConsume(PHONE, code);

        BizException error = assertThrows(BizException.class,
                () -> service.verifyAndConsume(PHONE, code));
        assertEquals("验证码错误或已失效，请重新获取", error.getMessage());
    }

    @Test
    void 超过五分钟视为过期() {
        String code = service.issue(PHONE);
        clock.plusSeconds(301);

        BizException error = assertThrows(BizException.class,
                () -> service.verifyAndConsume(PHONE, code));
        assertEquals("验证码已过期，请重新获取", error.getMessage());

        BizException again = assertThrows(BizException.class,
                () -> service.verifyAndConsume(PHONE, code));
        assertEquals("验证码错误或已失效，请重新获取", again.getMessage());
    }

    @Test
    void 重新获取后旧验证码失效() {
        String first = service.issue(PHONE);
        String second = first;
        for (int i = 0; i < 20 && second.equals(first); i++) {
            second = service.issue(PHONE);
        }
        assertNotEquals(first, second);

        BizException error = assertThrows(BizException.class,
                () -> service.verifyAndConsume(PHONE, first));
        assertEquals("验证码错误", error.getMessage());

        String latest = second;
        assertDoesNotThrow(() -> service.verifyAndConsume(PHONE, latest));
    }

    @Test
    void 空入参被拒() {
        BizException issueError = assertThrows(BizException.class, () -> service.issue(" "));
        assertEquals("手机号不能为空", issueError.getMessage());

        BizException verifyError = assertThrows(BizException.class,
                () -> service.verifyAndConsume("", ""));
        assertEquals("请输入手机号与验证码", verifyError.getMessage());
    }

    /** 可推进时间的 Clock，用于验证码过期测试。 */
    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void plusSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
