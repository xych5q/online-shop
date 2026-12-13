package com.group1.onlineshop.controller;

import com.group1.onlineshop.service.AddressBookService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 收货地址簿控制器（迭代 4 · D4-3，挑战需求 C 的 C.2.3）。
 *
 * <pre>
 * GET    /api/addresses            我的地址列表（默认在前，含 max=10 上限）
 * POST   /api/addresses            新增地址（body 见下）
 * PUT    /api/addresses/{id}       修改地址
 * DELETE /api/addresses/{id}       删除地址（最后一个不可删，默认地址要先改默认）
 * POST   /api/addresses/{id}/default  设为默认（唯一，自动清旧默认）
 * </pre>
 *
 * <p>请求体字段：{@code receiver}、{@code phone}、{@code province}、{@code city}、
 * {@code detail}、{@code tag}（选填）、{@code defaultAddress}（选填）。
 *
 * <p>鉴权：买家 token 从请求头 {@code X-Token} 取（兼容 {@code Authorization: Bearer}），
 * 校验失败 401；他人的地址一律 404「地址不存在」（不泄露存在性）。
 */
@RestController
@RequiredArgsConstructor
public class AddressBookController {

    private final AddressBookService addressBookService;

    @GetMapping("/api/addresses")
    public Map<String, Object> list(HttpServletRequest request) {
        return addressBookService.list(token(request));
    }

    @PostMapping("/api/addresses")
    public Map<String, Object> create(HttpServletRequest request,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return addressBookService.create(token(request), body == null ? Map.of() : body);
    }

    @PutMapping("/api/addresses/{id}")
    public Map<String, Object> update(HttpServletRequest request, @PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return addressBookService.update(token(request), id, body == null ? Map.of() : body);
    }

    @DeleteMapping("/api/addresses/{id}")
    public Map<String, Object> delete(HttpServletRequest request, @PathVariable long id) {
        return addressBookService.delete(token(request), id);
    }

    @PostMapping("/api/addresses/{id}/default")
    public Map<String, Object> setDefault(HttpServletRequest request, @PathVariable long id) {
        return addressBookService.setDefault(token(request), id);
    }

    private String token(HttpServletRequest request) {
        String t = request.getHeader("X-Token");
        if (t == null || t.isBlank()) {
            String auth = request.getHeader("Authorization");
            if (auth != null && auth.length() > 7 && auth.substring(0, 7).equalsIgnoreCase("Bearer ")) {
                t = auth.substring(7);
            }
        }
        return t == null ? "" : t.trim();
    }
}
