package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchScope;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Encodes / decodes the opaque `cursor` used for deep pagination.
 *
 * <p>Search pages up to the Elasticsearch result window keep ordinary
 * page-number navigation. Later pages use `search_after`; the cursor carries
 * the last sort values and a fingerprint of the query so it cannot be replayed
 * for a different account, query, type or page size.
 */
@Component
public class SearchCursorCodec {

    private static final int MAX_ENCODED_LENGTH = 16_384;

    private final ObjectMapper json;

    public SearchCursorCodec(ObjectMapper json) {
        this.json = json;
    }

    public String encode(SearchCursor cursor) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(json.writeValueAsString(cursor)
                            .getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("M10 search cursor encoding failed", exception);
        }
    }

    public SearchCursor decode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalidCursor();
        }
        if (raw.length() > MAX_ENCODED_LENGTH) {
            throw invalidCursor();
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(raw);
            SearchCursor cursor = json.readValue(
                    new String(bytes, StandardCharsets.UTF_8), SearchCursor.class);
            if (cursor.version() != SearchCursor.CURRENT_VERSION
                    || cursor.page() < 1
                    || cursor.fingerprint().isBlank()) {
                throw invalidCursor();
            }
            return cursor;
        } catch (IllegalArgumentException exception) {
            throw invalidCursor();
        } catch (RuntimeException exception) {
            throw invalidCursor();
        }
    }

    /**
     * Bind the cursor to the authenticated search context. The query itself is
     * hashed rather than stored so a cursor cannot leak report keywords.
     */
    public static String fingerprint(
            String query,
            String typeCode,
            int size,
            CurrentUser user,
            SearchScope scope) {
        String material = String.join("\u0000",
                query,
                typeCode,
                Integer.toString(size),
                user.accountId().value().toString(),
                user.schoolId().value().toString(),
                scope.student() ? "student" : "",
                scope.teacher() ? "teacher" : "");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static DomainException invalidCursor() {
        return new DomainException(
                ErrorCode.VALIDATION_ERROR, "分页游标无效，请重新搜索");
    }
}
