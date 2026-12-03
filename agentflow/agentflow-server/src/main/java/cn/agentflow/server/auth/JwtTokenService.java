package cn.agentflow.server.auth;

import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfMember;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight zero-dependency HS256 JWT service + salted SHA-256 password verification.
 */
@Service
@RequiredArgsConstructor
public class JwtTokenService {

    private final AgentFlowProperties properties;
    private final ObjectMapper objectMapper;

    @Data
    @Builder
    public static class AuthUser {
        private Long memberId;
        private String username;
        private String displayName;
        private String role;
        private String avatarColor;
    }

    public boolean verifyPassword(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null) return false;
        String computed = hashPassword(rawPassword);
        return MessageDigest.isEqual(
            computed.getBytes(StandardCharsets.UTF_8),
            storedHash.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
    }

    public String hashPassword(String rawPassword) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(("agentflow:" + rawPassword).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public String issueToken(AfMember member) {
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + properties.getAuth().getTokenExpireHours() * 3600L;

            String header = b64Url("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", member.getId());
            claims.put("username", member.getUsername());
            claims.put("displayName", member.getDisplayName());
            claims.put("role", member.getRole());
            claims.put("avatarColor", member.getAvatarColor());
            claims.put("iat", now);
            claims.put("exp", exp);

            String payload = b64Url(objectMapper.writeValueAsBytes(claims));
            String signingInput = header + "." + payload;
            String signature = b64Url(hmacSha256(signingInput));
            return signingInput + "." + signature;
        } catch (Exception e) {
            throw new IllegalStateException("签发 JWT 失败", e);
        }
    }

    public AuthUser parseAndVerify(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String[] parts = token.trim().split("\\.");
            if (parts.length != 3) return null;

            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return null;
            }

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});
            long exp = ((Number) claims.getOrDefault("exp", 0L)).longValue();
            if (Instant.now().getEpochSecond() > exp) {
                return null;
            }

            return AuthUser.builder()
                .memberId(((Number) claims.get("sub")).longValue())
                .username(String.valueOf(claims.get("username")))
                .displayName(String.valueOf(claims.get("displayName")))
                .role(String.valueOf(claims.get("role")))
                .avatarColor(String.valueOf(claims.getOrDefault("avatarColor", "#6366F1")))
                .build();
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        SecretKeySpec keySpec = new SecretKeySpec(
            properties.getAuth().getJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        mac.init(keySpec);
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
