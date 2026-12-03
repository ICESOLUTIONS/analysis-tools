package dk.ice.glacier.web;

public class SessionContext {
    private static final ThreadLocal<SessionContext> CURRENT = ThreadLocal.withInitial(SessionContext::new);

    public static SessionContext current() {
        return CURRENT.get();
    }

    public boolean isAdmin() {
        return true;
    }
}
