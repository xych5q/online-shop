package com.group1.onlineshop.agent;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 只处理 Agent+ 接口抛出的 {@link AgentException}，不影响原有 Web 端统一异常处理。
 */
@RestControllerAdvice
public class AgentExceptionHandler {

    @ExceptionHandler(AgentException.class)
    public ResponseEntity<AgentErrorResponse> handleAgent(AgentException e) {
        return ResponseEntity.status(e.getStatus()).body(e.toResponse());
    }
}
