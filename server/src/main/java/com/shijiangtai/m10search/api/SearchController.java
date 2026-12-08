package com.shijiangtai.m10search.api;

import com.shijiangtai.m10search.application.SearchApplicationService;
import com.shijiangtai.m10search.application.view.SearchResponse;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.CurrentUserProvider;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** M10 global search REST API (02 §4.9). */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    private final SearchApplicationService service;
    private final CurrentUserProvider currentUserProvider;
    private final SearchRoleResolver roleResolver;

    public SearchController(
            SearchApplicationService service,
            CurrentUserProvider currentUserProvider,
            SearchRoleResolver roleResolver) {
        this.service = service;
        this.currentUserProvider = currentUserProvider;
        this.roleResolver = roleResolver;
    }

    @GetMapping
    public SearchResponse search(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "all") String type,
            @RequestParam(defaultValue = "1") String page,
            @RequestParam(defaultValue = "20") String size,
            @RequestParam(required = false) String cursor) {
        CurrentUser user = currentUserProvider.require();
        return service.search(
                user,
                roleResolver.currentRoles(),
                q,
                type,
                parseNumber("page", page),
                parseNumber("size", size),
                cursor);
    }

    private static int parseNumber(String field, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new DomainException(
                    ErrorCode.VALIDATION_ERROR, field + " 必须是整数");
        }
    }
}
