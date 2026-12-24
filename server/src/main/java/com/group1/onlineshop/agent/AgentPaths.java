package com.group1.onlineshop.agent;

/** Agent+ 接口的路径集合，供拦截器与幂等过滤器共用。 */
public final class AgentPaths {

    public static final String[] PROTECTED = {
            "/api/agent/**",
            "/carts/**",
            "/checkout_sessions/**"
    };

    public static final String DISCOVERY = "/.well-known/acp.json";

    private AgentPaths() {
    }

    public static boolean isProtected(String path) {
        if (path == null) {
            return false;
        }
        if (path.equals("/carts") || path.equals("/checkout_sessions")) {
            return true;
        }
        for (String pattern : PROTECTED) {
            String prefix = pattern.substring(0, pattern.length() - 2);
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
