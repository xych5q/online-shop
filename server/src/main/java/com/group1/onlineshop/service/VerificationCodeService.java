package com.group1.onlineshop.service;

import com.group1.onlineshop.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代 5 D5-2 / T17：Web 手机号登录验证码。
 *
 * <p>演示环境不接短信网关：验证码通过页面提示区和服务端日志给出；规则见设计文档
 * 5.2 / T17——6 位数字、5 分钟内有效、成功使用一次后失效，新验证码会覆盖旧验证码。
 * 校错不消耗验证码，允许在有效期内重新输入；过期或已使用的验证码必须重新获取。
 */
@Service
@Slf4j
public class VerificationCodeService {

    private static final int CODE_LENGTH = 6;

    /** 默认 5 分钟，可通过 app.login-code.ttl-seconds 覆盖（单测用可控 Clock 验证过期）。 */
    @Value("${app.login-code.ttl-seconds:300}")
    private long ttlSeconds = 300;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, CodeEntry> codes = new ConcurrentHashMap<>();
    private final Clock clock;

    public VerificationCodeService() {
        this(Clock.systemDefaultZone());
    }

    /**
     * 可注入时钟的构造器，供单元测试推进时间验证 TTL；Spring 使用无参构造器。
     */
    public VerificationCodeService(Clock clock) {
        this.clock = clock;
    }

    /**
     * 生成并保存验证码；同一手机号重复获取时旧验证码立即失效。
     *
     * @return 6 位数字验证码（演示环境通过页面提示区展示）
     */
    public String issue(String phone) {
        String tel = phone == null ? "" : phone.trim();
        if (tel.isEmpty()) {
            throw new BizException("手机号不能为空");
        }
        String code = String.format("%0" + CODE_LENGTH + "d", random.nextInt(1_000_000));
        long expiresAt = clock.millis() + ttlSeconds * 1000;
        codes.put(tel, new CodeEntry(code, expiresAt));
        log.info("D5-2 登录验证码 phone={} code={} ttl={}s（演示环境不发送短信）",
                tel, code, ttlSeconds);
        return code;
    }

    /**
     * 校验并消耗验证码：错误不消耗，成功后立即失效；过期则清除并要求重新获取。
     */
    public void verifyAndConsume(String phone, String code) {
        String tel = phone == null ? "" : phone.trim();
        String input = code == null ? "" : code.trim();
        if (tel.isEmpty() || input.isEmpty()) {
            throw new BizException("请输入手机号与验证码");
        }
        CodeEntry entry = codes.get(tel);
        if (entry == null) {
            throw new BizException("验证码错误或已失效，请重新获取");
        }
        if (clock.millis() > entry.expiresAt()) {
            codes.remove(tel, entry);
            throw new BizException("验证码已过期，请重新获取");
        }
        if (!entry.code().equals(input)) {
            throw new BizException("验证码错误");
        }
        if (!codes.remove(tel, entry)) {
            throw new BizException("验证码已使用，请重新获取");
        }
    }

    /** 验证码有效期（秒），供接口返回给页面做提示。 */
    public long ttlSeconds() {
        return ttlSeconds;
    }

    private record CodeEntry(String code, long expiresAt) {
    }
}
