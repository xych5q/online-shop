package com.group1.onlineshop;

import com.group1.onlineshop.agent.AgentErrorResponse;
import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.service.BuyerIdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 迭代 5 D5-1 / T12：手机号身份锚与自动建号的单元测试。
 *
 * <p>覆盖协议错误（400 INVALID_PARAMS + $.buyer.phone）、已注册手机号返回既有账号、
 * 未注册自动建号、用户名撞名后缀，以及 BCrypt 初始密码与账号字段边界。
 */
@ExtendWith(MockitoExtension.class)
class BuyerIdentityServiceTest {

    @Mock
    private BuyerRepository buyerRepository;

    private BuyerIdentityService identityService;

    @BeforeEach
    void setUp() {
        identityService = new BuyerIdentityService(buyerRepository);
    }

    @Test
    void 手机号缺失返回协议错误与字段路径() {
        AgentException ex = assertThrows(AgentException.class,
                () -> identityService.resolveOrCreateByPhone(null));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        AgentErrorResponse response = ex.toResponse();
        assertEquals("invalid_request", response.type());
        assertEquals("INVALID_PARAMS", response.code());
        assertEquals("buyer.phone 不能为空", response.message());
        assertEquals("$.buyer.phone", response.param());
        verifyNoInteractions(buyerRepository);
    }

    @Test
    void 空白手机号返回协议错误() {
        AgentException ex = assertThrows(AgentException.class,
                () -> identityService.resolveOrCreateByPhone("   "));

        assertEquals("buyer.phone 不能为空", ex.getMessage());
        assertEquals("$.buyer.phone", ex.toResponse().param());
        verifyNoInteractions(buyerRepository);
    }

    @Test
    void 手机号长度超过字段上限返回协议错误() {
        AgentException ex = assertThrows(AgentException.class,
                () -> identityService.resolveOrCreateByPhone("138000000001380000000"));

        assertEquals("buyer.phone 不能超过 20 个字符", ex.getMessage());
        assertEquals("INVALID_PARAMS", ex.toResponse().code());
        verifyNoInteractions(buyerRepository);
    }

    @Test
    void 已注册手机号直接返回既有账号() {
        Buyer existing = buyer("13800000001", "老买家", LocalDateTime.now().minusDays(5));
        when(buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc("13800000001"))
                .thenReturn(Optional.of(existing));

        Buyer returned = identityService.resolveOrCreateByPhone(" 13800000001 ");

        assertSame(existing, returned);
        verify(buyerRepository, never()).save(any());
        verify(buyerRepository, never()).existsByUsernameIgnoreCase(anyString());
    }

    @Test
    void 未注册手机号自动建号并使用手机号作用户名() {
        when(buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc("13800000009"))
                .thenReturn(Optional.empty());
        when(buyerRepository.existsByUsernameIgnoreCase("13800000009")).thenReturn(false);
        when(buyerRepository.save(any(Buyer.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Buyer created = identityService.resolveOrCreateByPhone("13800000009");

        assertEquals("13800000009", created.getUsername());
        assertEquals("13800000009", created.getPhone());
        assertNotNull(created.getCreatedAt());
        assertNull(created.getToken());
        assertNull(created.getDefaultLocation());
        assertNotNull(created.getPasswordHash());
        assertTrue(created.getPasswordHash().startsWith("$2"));
        assertEquals(60, created.getPasswordHash().length());
        verify(buyerRepository).save(created);
    }

    @Test
    void 自动建号用户名撞名时追加后缀且不改手机号() {
        when(buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc("13800000009"))
                .thenReturn(Optional.empty());
        when(buyerRepository.existsByUsernameIgnoreCase("13800000009")).thenReturn(true);
        when(buyerRepository.existsByUsernameIgnoreCase("13800000009_1")).thenReturn(false);
        when(buyerRepository.save(any(Buyer.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Buyer created = identityService.resolveOrCreateByPhone("13800000009");

        assertEquals("13800000009_1", created.getUsername());
        assertEquals("13800000009", created.getPhone());
    }

    @Test
    void 超长手机号撞名时用户名截断并仍遵守20字符上限() {
        String phone = "13800000009138000000";
        String expectedUsername = phone.substring(0, 18) + "_1";
        when(buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc(phone))
                .thenReturn(Optional.empty());
        when(buyerRepository.existsByUsernameIgnoreCase(phone)).thenReturn(true);
        when(buyerRepository.existsByUsernameIgnoreCase(expectedUsername)).thenReturn(false);
        when(buyerRepository.save(any(Buyer.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Buyer created = identityService.resolveOrCreateByPhone(phone);

        assertEquals(expectedUsername, created.getUsername());
        assertEquals(20, created.getUsername().length());
        assertEquals(phone, created.getPhone());
    }

    private Buyer buyer(String phone, String username, LocalDateTime createdAt) {
        Buyer buyer = new Buyer();
        buyer.setUsername(username);
        buyer.setPhone(phone);
        buyer.setCreatedAt(createdAt);
        return buyer;
    }
}
