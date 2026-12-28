package com.group1.onlineshop.service;

import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.repository.BuyerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;

/**
 * 迭代 5 D5-1：Agent+ 手机号身份锚与自动建号服务。
 *
 * <p>供 W5-2 的 {@code POST /checkout_sessions/{id}/complete} 调用：
 * <ul>
 *   <li>{@code buyer.phone} 必填；缺失由本服务抛出 {@link AgentException}，
 *       经 {@code AgentExceptionHandler} 返回 400 + {@code INVALID_PARAMS}，
 *       param 固定为 {@code $.buyer.phone}（设计文档 5.2 / T12）。</li>
 *   <li>手机号已注册：返回该手机号对应的账号；历史同号多账号按注册时间最早（id 兜底）归属。</li>
 *   <li>手机号未注册：自动创建账号，用户名默认用手机号，随机初始密码（仅存 BCrypt 哈希）；
 *       用户名已被占用（包括被别的手机号账号占用）时加 {@code _1}、{@code _2} 后缀，
 *       手机号本身始终保存真实值。</li>
 * </ul>
 *
 * <p>接口边界：本服务不处理结算会话、订单或库存；W5-2 只依赖本方法拿到已绑定买家账号后落单。
 */
@Service
@RequiredArgsConstructor
public class BuyerIdentityService {

    /** 与 Buyer.phone / Buyer.username 列长度保持一致 */
    private static final int MAX_PHONE_LENGTH = 20;
    private static final int MAX_USERNAME_LENGTH = 20;
    private static final int MAX_USERNAME_SUFFIX = 999;
    private static final String PHONE_PARAM = "$.buyer.phone";

    private final BuyerRepository buyerRepository;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    /**
     * 按手机号匹配买家账号；未注册时自动建号。
     *
     * @param phone 请求里 {@code buyer.phone} 的原始值（由 W5-2 传入）
     * @return 已注册账号（最早的）或新创建的账号
     * @throws AgentException phone 缺失/超长时抛出 400 INVALID_PARAMS，param 为 {@code $.buyer.phone}
     */
    @Transactional
    public Buyer resolveOrCreateByPhone(String phone) {
        String tel = phone == null ? "" : phone.trim();
        if (tel.isEmpty()) {
            throw AgentException.invalidParams("buyer.phone 不能为空", PHONE_PARAM);
        }
        if (tel.length() > MAX_PHONE_LENGTH) {
            throw AgentException.invalidParams("buyer.phone 不能超过 20 个字符", PHONE_PARAM);
        }

        // 历史脏数据可能同号多账号：按 createdAt 最早归属；正常数据触不到多行。
        return buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc(tel)
                .orElseGet(() -> createBuyerForPhone(tel));
    }

    private Buyer createBuyerForPhone(String phone) {
        Buyer buyer = new Buyer();
        buyer.setUsername(availableUsername(phone));
        buyer.setPasswordHash(passwordEncoder.encode(randomPassword()));
        buyer.setPhone(phone);
        buyer.setDefaultLocation(null);
        buyer.setCreatedAt(LocalDateTime.now());
        buyer.setToken(null);
        return buyerRepository.save(buyer);
    }

    /**
     * 用户名默认等于手机号；仅当用户名撞名时加后缀。
     * 撞名可能是同号重名，也可能是另一个手机号账号恰好用手机号当用户名（T12：不算同一人）。
     */
    private String availableUsername(String phone) {
        String base = clipUsername(phone);
        if (!buyerRepository.existsByUsernameIgnoreCase(base)) {
            return base;
        }
        for (int i = 1; i <= MAX_USERNAME_SUFFIX; i++) {
            String suffix = "_" + i;
            String candidate = clipUsername(base, MAX_USERNAME_LENGTH - suffix.length()) + suffix;
            if (!buyerRepository.existsByUsernameIgnoreCase(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("自动建号用户名后缀已用尽");
    }

    private static String clipUsername(String phone) {
        return clipUsername(phone, MAX_USERNAME_LENGTH);
    }

    private static String clipUsername(String base, int maxLength) {
        return base.length() <= maxLength ? base : base.substring(0, maxLength);
    }

    /** 随机初始密码：固定含字母与数字，满足 Web 原登录密码规则；明文不落库、不返回。 */
    private String randomPassword() {
        StringBuilder sb = new StringBuilder("A1");
        for (int i = 0; i < 12; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        sb.append((char) ('0' + random.nextInt(10)));
        return sb.toString();
    }
}
