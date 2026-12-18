package com.medstore.server;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import com.medstore.rpc.Json;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Turns {@code POST /api/rpc/{target}/{method}} into a call on the matching server-side
 * DAO or service.
 *
 *  - Only registered targets are reachable; only their own public instance methods.
 *  - Methods that take a java.sql.Connection are never reachable (internal steps).
 *  - Arguments are decoded with the method's declared generic parameter types.
 *  - Optional results are unwrapped to value-or-null (the client re-wraps them).
 *  - Password hashes are blanked on every User that leaves the server.
 */
public final class RpcDispatcher {

    /** An error to send back with a specific HTTP status. */
    public static final class RpcException extends RuntimeException {
        public final int status;
        public final String type;
        public RpcException(int status, String type, String message) {
            super(message);
            this.status = status;
            this.type = type;
        }
    }

    private final Map<String, Object> targets = new LinkedHashMap<>();
    /** target → method name → candidate methods (by arity). */
    private final Map<String, Map<String, List<Method>>> methods = new HashMap<>();
    private final Gson gson = Json.gson();

    public void register(String name, Object instance) {
        targets.put(name, instance);
        Map<String, List<Method>> byName = new HashMap<>();
        for (Method m : instance.getClass().getMethods()) {
            if (m.getDeclaringClass() == Object.class) continue;
            if (Modifier.isStatic(m.getModifiers())) continue;
            if (takesConnection(m)) continue;
            byName.computeIfAbsent(m.getName(), k -> new ArrayList<>()).add(m);
        }
        methods.put(name, byName);
    }

    public Map<String, Object> targets() { return targets; }

    private static boolean takesConnection(Method m) {
        for (Class<?> p : m.getParameterTypes()) if (Connection.class.isAssignableFrom(p)) return true;
        return false;
    }

    /**
     * Runs one call for an already-authenticated user (the SessionManager scope is set
     * by the caller). Returns the JSON for the "result" field.
     */
    public JsonElement invoke(String target, String methodName, JsonArray args,
                              UserRole role, boolean atMainBranch, boolean approved) throws Exception {
        Object instance = targets.get(target);
        if (instance == null) throw new RpcException(404, "NotFound", "Unknown target: " + target);

        List<Method> candidates = methods.get(target).get(methodName);
        int argc = args == null ? 0 : args.size();
        Method method = null;
        if (candidates != null) {
            for (Method m : candidates) if (m.getParameterCount() == argc) { method = m; break; }
        }
        if (method == null) {
            throw new RpcException(404, "NotFound", "Unknown operation: " + target + "." + methodName + "/" + argc);
        }
        switch (AccessPolicy.decide(target, methodName, role, atMainBranch, approved)) {
            case ALLOW -> { }
            case NEEDS_APPROVAL -> {
                AccessPolicy.Rule r = AccessPolicy.rule(target, methodName);
                throw new com.medstore.util.Approvals.ApprovalRequiredException(
                        r.permission().label() + " needs the Branch Head's approval.");
            }
            case DENY -> {
                auditDenied(target, methodName, role);
                throw new RpcException(403, "Forbidden", "Your role (" + (role == null ? "none" : role.label())
                        + ") may not do this (" + target + "." + methodName + ")");
            }
        }

        Type[] paramTypes = method.getGenericParameterTypes();
        Object[] callArgs = new Object[argc];
        for (int i = 0; i < argc; i++) {
            JsonElement el = args.get(i);
            callArgs[i] = (el == null || el instanceof JsonNull)
                    ? defaultFor(method.getParameterTypes()[i])
                    : gson.fromJson(el, paramTypes[i]);
        }

        Object result;
        try {
            result = method.invoke(instance, callArgs);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new RuntimeException(cause);
        }

        Type returnType = method.getGenericReturnType();
        if (result instanceof Optional) {
            result = ((Optional<?>) result).orElse(null);
            returnType = optionalValueType(returnType);
        }
        if (method.getReturnType() == void.class) return JsonNull.INSTANCE;
        scrub(result);
        return gson.toJsonTree(result, returnType);
    }

    /** Every refused call goes to the audit log (who, which role, what). */
    private static void auditDenied(String target, String method, UserRole role) {
        try {
            com.medstore.dao.AuditDAO.log("ACCESS_DENIED", target, method, null, null,
                    "Refused for role " + (role == null ? "none" : role.name()));
        } catch (Exception e) {
            // never let audit trouble hide the 403
        }
    }

    private static Object defaultFor(Class<?> t) {
        if (!t.isPrimitive()) return null;
        if (t == boolean.class) return false;
        if (t == char.class)    return '\0';
        if (t == long.class)    return 0L;
        if (t == double.class)  return 0d;
        if (t == float.class)   return 0f;
        if (t == short.class)   return (short) 0;
        if (t == byte.class)    return (byte) 0;
        return 0;
    }

    private static Type optionalValueType(Type t) {
        if (t instanceof ParameterizedType) return ((ParameterizedType) t).getActualTypeArguments()[0];
        return Object.class;
    }

    /** Never let password hashes leave the server. */
    private static void scrub(Object o) {
        if (o instanceof User) ((User) o).setPasswordHash(null);
        else if (o instanceof Collection) for (Object e : (Collection<?>) o) scrub(e);
        else if (o instanceof Map) for (Object e : ((Map<?, ?>) o).values()) scrub(e);
    }
}
