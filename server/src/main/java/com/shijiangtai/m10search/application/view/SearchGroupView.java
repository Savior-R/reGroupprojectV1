package com.shijiangtai.m10search.application.view;

import java.util.List;

/** Result group for one object type. Counts are already permission-filtered. */
public record SearchGroupView(String type, String label, long total, List<SearchItemView> items) {

    public SearchGroupView {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
