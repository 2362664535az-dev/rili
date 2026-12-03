package cn.agentflow.server.auth;

public final class AuthContext {

    private static final ThreadLocal<JwtTokenService.AuthUser> CURRENT = new ThreadLocal<>();

    private AuthContext() {}

    public static void set(JwtTokenService.AuthUser user) {
        CURRENT.set(user);
    }

    public static JwtTokenService.AuthUser get() {
        return CURRENT.get();
    }

    public static boolean isAdmin() {
        JwtTokenService.AuthUser u = CURRENT.get();
        return u != null && "ADMIN".equalsIgnoreCase(u.getRole());
    }

    public static void clear() {
        CURRENT.remove();
    }
}
