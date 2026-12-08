package com.shijiangtai.m9chat.application.view;

import java.util.List;
import java.util.UUID;

/** Contact shown in the message center and contact picker. */
public record ChatContactView(
        UUID accountId,
        String username,
        String role,
        List<SharedCourseView> sharedCourses,
        boolean online) {

    public record SharedCourseView(UUID id, String name) {
    }
}
