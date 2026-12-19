package com.shijiangtai.shared.observability;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system/logs")
public class SystemLogController {

    private final LogQueryService service;

    public SystemLogController(LogQueryService service) {
        this.service = service;
    }

    @GetMapping
    public LogQueryResponse query(
            @RequestParam(name = "service", required = false) List<String> service,
            @RequestParam(name = "level", required = false) List<String> level,
            @RequestParam(name = "trace_id", required = false) String traceId,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "direction", required = false) String direction) {
        return this.service.query(service, level, traceId, keyword, from, to, limit, direction);
    }
}
