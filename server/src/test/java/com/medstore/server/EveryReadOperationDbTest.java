package com.medstore.server;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.config.SchemaInitializer;
import com.medstore.model.*;
import com.medstore.util.SessionManager;
import org.junit.jupiter.api.*;

import java.lang.reflect.*;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs every list, search and report the desktop can ask for once, against a real database. The answers
 * are not checked, only that the SQL is valid: a wrong column name or a miscounted parameter fails here
 * instead of on a shop's screen. Needs a throw-away database: DB_HOST set and DB_NAME ending in "_test".
 */
class EveryReadOperationDbTest {

    @BeforeAll static void connect() {
        String name = System.getenv("DB_NAME");
        assumeTrue(System.getenv("DB_HOST") != null && name != null && name.endsWith("_test"), "no test database named");
        DatabaseConfig.init();
        SchemaInitializer.run();
    }

    @AfterEach void end() { SessionManager.end(); }

    private static boolean reads(String m) {
        return m.matches("(find|search|get|load|list|count|analyze|recent|sold|preview).*");
    }

    private static Object sample(Class<?> t) throws Exception {
        if (t == String.class) return "a";
        if (t == long.class || t == Long.class) return 1L;
        if (t == int.class || t == Integer.class) return 30;
        if (t == boolean.class || t == Boolean.class) return true;
        if (t == LocalDate.class) return LocalDate.now();
        if (t == LocalDateTime.class) return LocalDateTime.now();
        if (t == List.class || t == Collection.class) return new ArrayList<>();
        if (t == Map.class) return new HashMap<>();
        if (t.isEnum()) return t.getEnumConstants()[0];
        if (t == java.math.BigDecimal.class) return java.math.BigDecimal.ONE;
        return t.getDeclaredConstructor().newInstance();
    }

    private static List<String> runAll(String view) throws Exception {
        String branch = AppConfig.getMainBranchCode();
        List<String> bad = new ArrayList<>();
        int ran = 0;
        for (var target : AccessPolicyTest.TARGETS.entrySet()) {
            Class<?> cls = Class.forName(target.getValue());
            Object o = cls.getDeclaredConstructor().newInstance();
            for (Method m : cls.getMethods()) {
                if (m.getDeclaringClass() == Object.class || Modifier.isStatic(m.getModifiers()) || !reads(m.getName())) continue;
                if (Arrays.asList(m.getParameterTypes()).contains(java.sql.Connection.class)) continue;
                Object[] args = new Object[m.getParameterCount()];
                for (int i = 0; i < args.length; i++) args[i] = sample(m.getParameterTypes()[i]);
                SessionManager.begin(new SessionManager.RequestScope(
                        new User("tester", "Tester", "", UserRole.BRANCH_HEAD, branch, 1), view, true));
                try {
                    m.invoke(o, args);
                } catch (InvocationTargetException e) {
                    Throwable t = e.getCause();
                    // "not found" and the like are fine answers to made-up arguments; broken SQL is not
                    if (t instanceof SQLException || t instanceof NullPointerException || t instanceof ClassCastException)
                        bad.add(target.getKey() + "." + m.getName() + ": " + t);
                } finally {
                    SessionManager.end();
                }
                ran++;
            }
        }
        assertTrue(ran > 100, "only " + ran + " operations found");
        return bad;
    }

    @Test void inOneBranch() throws Exception {
        List<String> bad = runAll(AppConfig.getMainBranchCode());
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }

    @Test void inAllBranches() throws Exception {
        List<String> bad = runAll(null);
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }
}
