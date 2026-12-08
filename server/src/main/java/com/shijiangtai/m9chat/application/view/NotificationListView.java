package com.shijiangtai.m9chat.application.view;

import java.util.List;

public record NotificationListView(
        List<NotificationView> items,
        int messageUnread,
        int systemUnread,
        int totalUnread) {
}
