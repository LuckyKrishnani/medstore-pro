package com.medstore.rpc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The one JSON configuration shared by the cloud server and the desktop client.
 *
 * Two things plain Gson gets wrong for this app, fixed here:
 *  1. java.time types (LocalDate / LocalDateTime / LocalTime) — written as ISO strings.
 *  2. Map&lt;String,Object&gt; values (report rows) — plain JSON turns every number into a
 *     Double, but the UI casts report values to BigDecimal / Long. Values inside such
 *     maps are written with a type tag so the exact Java type comes back on the client.
 */
public final class Json {

    private Json() {}

    private static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(LocalDate.class, new IsoAdapter<>(LocalDate::parse).nullSafe())
            .registerTypeAdapter(LocalDateTime.class, new IsoAdapter<>(LocalDateTime::parse).nullSafe())
            .registerTypeAdapter(LocalTime.class, new IsoAdapter<>(LocalTime::parse).nullSafe())
            .registerTypeAdapterFactory(new TaggedObjectMapFactory())
            .create();

    public static Gson gson() { return GSON; }

    // ── java.time ────────────────────────────────────────────────────────────

    private static final class IsoAdapter<T> extends TypeAdapter<T> {
        private final java.util.function.Function<String, T> parser;
        IsoAdapter(java.util.function.Function<String, T> parser) { this.parser = parser; }
        @Override public void write(JsonWriter out, T value) throws IOException { out.value(value.toString()); }
        @Override public T read(JsonReader in) throws IOException { return parser.apply(in.nextString()); }
    }

    // ── Map<String, Object> with exact value types ───────────────────────────

    /** Applies to any Map whose value type is exactly Object (e.g. report rows). */
    private static final class TaggedObjectMapFactory implements TypeAdapterFactory {
        @Override
        @SuppressWarnings("unchecked")
        public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
            if (!Map.class.isAssignableFrom(type.getRawType())) return null;
            Type t = type.getType();
            if (!(t instanceof ParameterizedType)) return null;
            Type[] args = ((ParameterizedType) t).getActualTypeArguments();
            if (args.length != 2 || args[1] != Object.class) return null;
            return (TypeAdapter<T>) new TaggedMapAdapter().nullSafe();
        }
    }

    private static final class TaggedMapAdapter extends TypeAdapter<Map<String, Object>> {
        @Override
        public void write(JsonWriter out, Map<String, Object> map) throws IOException {
            out.beginObject();
            for (Map.Entry<String, Object> e : map.entrySet()) {
                out.name(String.valueOf(e.getKey()));
                writeTagged(out, e.getValue());
            }
            out.endObject();
        }

        @Override
        public Map<String, Object> read(JsonReader in) throws IOException {
            Map<String, Object> map = new LinkedHashMap<>();
            in.beginObject();
            while (in.hasNext()) map.put(in.nextName(), readTagged(in));
            in.endObject();
            return map;
        }
    }

    /** Writes [tag, value] for a value whose static type is Object. */
    static void writeTagged(JsonWriter out, Object v) throws IOException {
        if (v == null) { out.nullValue(); return; }
        String tag; String s;
        if (v instanceof String)             { out.value((String) v); return; }
        else if (v instanceof Boolean)       { out.value((Boolean) v); return; }
        else if (v instanceof BigDecimal)    { tag = "D";  s = ((BigDecimal) v).toPlainString(); }
        else if (v instanceof Long)          { tag = "J";  s = v.toString(); }
        else if (v instanceof Integer || v instanceof Short || v instanceof Byte)
                                             { tag = "I";  s = v.toString(); }
        else if (v instanceof BigInteger)    { tag = "BI"; s = v.toString(); }
        else if (v instanceof Double || v instanceof Float)
                                             { tag = "F";  s = v.toString(); }
        else if (v instanceof java.sql.Timestamp) { tag = "DT"; s = ((java.sql.Timestamp) v).toLocalDateTime().toString(); }
        else if (v instanceof java.sql.Date) { tag = "DA"; s = ((java.sql.Date) v).toLocalDate().toString(); }
        else if (v instanceof java.sql.Time) { tag = "TI"; s = ((java.sql.Time) v).toLocalTime().toString(); }
        else if (v instanceof LocalDateTime) { tag = "DT"; s = v.toString(); }
        else if (v instanceof LocalDate)     { tag = "DA"; s = v.toString(); }
        else if (v instanceof LocalTime)     { tag = "TI"; s = v.toString(); }
        else if (v instanceof java.util.Date){ tag = "DT"; s = new java.sql.Timestamp(((java.util.Date) v).getTime()).toLocalDateTime().toString(); }
        else                                 { out.value(v.toString()); return; }
        out.beginArray().value(tag).value(s).endArray();
    }

    static Object readTagged(JsonReader in) throws IOException {
        JsonToken tok = in.peek();
        switch (tok) {
            case NULL:    in.nextNull(); return null;
            case STRING:  return in.nextString();
            case BOOLEAN: return in.nextBoolean();
            case NUMBER:  return new BigDecimal(in.nextString());
            case BEGIN_ARRAY: {
                in.beginArray();
                String tag = in.nextString();
                String s = in.nextString();
                in.endArray();
                switch (tag) {
                    case "D":  return new BigDecimal(s);
                    case "J":  return Long.valueOf(s);
                    case "I":  return Integer.valueOf(s);
                    case "BI": return new BigInteger(s);
                    case "F":  return Double.valueOf(s);
                    case "DT": return LocalDateTime.parse(s);
                    case "DA": return LocalDate.parse(s);
                    case "TI": return LocalTime.parse(s);
                    default: throw new JsonParseException("Unknown value tag: " + tag);
                }
            }
            default: throw new JsonParseException("Unexpected token in tagged map: " + tok);
        }
    }
}
