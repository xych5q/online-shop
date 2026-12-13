package com.group1.onlineshop.domain;

/**
 * 领域异常（迭代 4 · C4-2 DDD 骨架）。
 *
 * <p>值对象构造校验失败、聚合非法状态流转时抛出（SRS 第 7 章 DDD 约定：
 * 值对象构造时校验无副作用；聚合根靠业务方法流转，非法流转由聚合自己抛领域异常）。
 * 本类零 Spring 依赖，application 层捕获后翻译成面向用户的提示。
 */
public class DomainException extends RuntimeException {

    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
