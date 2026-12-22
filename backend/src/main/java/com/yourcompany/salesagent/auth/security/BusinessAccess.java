package com.yourcompany.salesagent.auth.security;

import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;

public final class BusinessAccess {
    private static final Set<String> WRITERS = Set.of("OWNER", "ADMIN", "MANAGER", "SALES");
    private static final Set<String> MANAGERS = Set.of("OWNER", "ADMIN", "MANAGER");
    private static final Set<String> ADMINS = Set.of("OWNER", "ADMIN");
    private BusinessAccess() { }

    public static UUID organizationId(AuthPrincipal actor) {
        if (actor == null || actor.organizationId() == null) throw new AccessDeniedException("请先登录");
        return actor.organizationId();
    }

    public static void requireWriter(AuthPrincipal actor) {
        organizationId(actor);
        if (actor.role() == null || !WRITERS.contains(actor.role())) throw new AccessDeniedException("当前账号仅可查看业务资料");
    }

    public static void requireManager(AuthPrincipal actor) {
        organizationId(actor);
        if (actor.role() == null || !MANAGERS.contains(actor.role())) throw new AccessDeniedException("仅团队主管或管理员可执行此操作");
    }

    public static void requireAdmin(AuthPrincipal actor) {
        organizationId(actor);
        if (actor.role() == null || !ADMINS.contains(actor.role())) throw new AccessDeniedException("仅团队管理员或所有者可执行此操作");
    }

    public static boolean isManager(AuthPrincipal actor) {
        return actor != null && actor.role() != null && MANAGERS.contains(actor.role());
    }
}
