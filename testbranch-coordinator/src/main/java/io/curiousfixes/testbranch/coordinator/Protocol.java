package io.curiousfixes.testbranch.coordinator;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;

final class Protocol {
    private static final ObjectMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16)
                    .maxStringLength(8192).maxNumberLength(32).build()).build())
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    static String encode(Object value) throws IOException { return JSON.writeValueAsString(value); }
    static <T> T decode(byte[] bytes, Class<T> type) throws IOException { return JSON.readValue(bytes, type); }
    static String baselineHash(String sql) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(sql.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    record Acquire(String requestId, String workerName, long processId, long processStartMillis, String baselineSha256) {
        Acquire(String requestId, String workerName, long processId, long processStartMillis) {
            this(requestId, workerName, processId, processStartMillis, null);
        }
    }
    record Release(String requestId, String leaseToken) { }
    record Discovery(String url, String token) { }
    private Protocol() { }
}
