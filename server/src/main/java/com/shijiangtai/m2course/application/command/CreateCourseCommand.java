package com.shijiangtai.m2course.application.command;

import com.shijiangtai.m2course.domain.MajorId;
import com.shijiangtai.shared.domain.AccountId;
import java.time.Instant;
import java.util.List;

/** 创建课程命令：name + 专业范围（至少一个）+ 可选编码 / 简介 / end_at / 初始老师组。 */
public record CreateCourseCommand(
        String name,
        List<MajorId> majorIds,
        Instant endAt,
        String code,
        String description,
        List<AccountId> teacherIds) {

    public CreateCourseCommand(String name, List<MajorId> majorIds, Instant endAt) {
        this(name, majorIds, endAt, null, null, List.of());
    }
}
