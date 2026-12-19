package com.shijiangtai.m1auth.api;

import com.shijiangtai.m1auth.application.SystemDashboardService;
import com.shijiangtai.m1auth.application.SystemDashboardView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统管理员数据大屏（20 §3、02 §4.1）。
 *
 * <p>仅 {@code system:dashboard} 权限（系统管理员）可访问；返回跨校聚合统计，
 * 不包含个人明细。默认近 7 天趋势，可通过 {@code days} 指定 1—90 天。
 */
@RestController
@RequestMapping("/api/v1/system/dashboard")
public class SystemDashboardController {

    private final SystemDashboardService service;

    public SystemDashboardController(SystemDashboardService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    public SystemDashboardView overview(
            @RequestParam(name = "days", required = false) Integer days) {
        return service.overview(days);
    }
}
