package com.shijiangtai.m1auth.api;

import com.shijiangtai.m1auth.application.SystemAuditService;
import com.shijiangtai.m1auth.application.SystemAuditView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统管理员只读审计查看（16 §12、20 §3.3）。
 *
 * <p>仅 {@code system:audit} 权限（系统管理员）可访问；按类别查询既有业务审计表，
 * 不提供导出 / 修改 / 删除，也不写任何业务表。
 */
@RestController
@RequestMapping("/api/v1/system/audit")
public class SystemAuditController {

    private final SystemAuditService service;

    public SystemAuditController(SystemAuditService service) {
        this.service = service;
    }

    @GetMapping
    public SystemAuditView list(
            @RequestParam(name = "category") String category,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "limit", required = false) Integer limit) {
        return service.list(category, from, to, keyword, limit);
    }
}
