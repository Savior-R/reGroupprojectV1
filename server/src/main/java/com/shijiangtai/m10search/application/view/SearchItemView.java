package com.shijiangtai.m10search.application.view;

import java.util.List;
import java.util.Map;

/** One grouped item in the `/api/v1/search` response (02 §4.9 / 18 §6.1). */
public record SearchItemView(
        String id,
        String type,
        String title,
        String description,
        Map<String, String> highlight,
        String url,
        Map<String, Object> meta) {

    public SearchItemView {
        highlight = highlight == null ? Map.of() : Map.copyOf(highlight);
        meta = meta == null ? Map.of() : Map.copyOf(meta);
    }
}
