package com.shijiangtai.m1auth.application;

import com.shijiangtai.m1auth.application.port.SystemAuditQuery;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** 系统管理员只读审计查询（16 §12；登录审计 / 课程审计 / 课堂事件）。 */
@Service
public class SystemAuditService {

    public static final String CATEGORY_LOGIN = "login";
    public static final String CATEGORY_COURSE = "course";
    public static final String CATEGORY_CLASSROOM = "classroom";

    static final Set<String> CATEGORIES =
            Set.of(CATEGORY_LOGIN, CATEGORY_COURSE, CATEGORY_CLASSROOM);
    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 500;
    private static final int MAX_KEYWORD = 200;
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private final SystemAuditQuery query;
    private final Clock clock;

    public SystemAuditService(SystemAuditQuery query, Clock clock) {
        this.query = query;
        this.clock = clock;
    }

    public SystemAuditView list(
            String category, String from, String to, String keyword, Integer limit) {
        String normalizedCategory = category == null
                ? ""
                : category.trim().toLowerCase(Locale.ROOT);
        if (!CATEGORIES.contains(normalizedCategory)) {
            throw new DomainException(
                    ErrorCode.INVALID_ARGUMENT,
                    "category 必须为 login / course / classroom");
        }

        int effectiveLimit = limit == null ? DEFAULT_LIMIT : limit;
        if (effectiveLimit < 1 || effectiveLimit > MAX_LIMIT) {
            throw new DomainException(
                    ErrorCode.INVALID_ARGUMENT, "limit 必须在 1—" + MAX_LIMIT + " 之间");
        }

        Instant fromInstant = parseOptionalInstant(from, "from");
        Instant toInstant = parseOptionalInstant(to, "to");
        if (fromInstant != null && toInstant != null && !fromInstant.isBefore(toInstant)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "from 必须早于 to");
        }

        String normalizedKeyword = normalizeKeyword(keyword);
        Instant generatedAt = clock.instant();
        return new SystemAuditView(
                generatedAt,
                normalizedCategory,
                effectiveLimit,
                query.query(normalizedCategory, fromInstant, toInstant, normalizedKeyword, effectiveLimit));
    }

    private static Instant parseOptionalInstant(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException exception) {
            throw new DomainException(
                    ErrorCode.INVALID_ARGUMENT, field + " 必须为 ISO-8601 时间");
        }
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String cleaned = CONTROL.matcher(keyword.trim()).replaceAll("");
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.length() > MAX_KEYWORD) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "keyword 过长");
        }
        return cleaned;
    }
}
