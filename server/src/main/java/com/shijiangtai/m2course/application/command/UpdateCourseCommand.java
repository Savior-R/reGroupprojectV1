package com.shijiangtai.m2course.application.command;

import java.time.Instant;

/**
 * 编辑课程命令。
 *
 * <p>学校、专业范围创建后不可修改；只能改名称、编码、简介与 end_at。字段均为 PATCH 语义：
 * 未传表示不改，传 null 表示清空（编码 / 简介 / end_at 允许清空）。
 */
public record UpdateCourseCommand(
        Patch<String> name,
        Patch<Instant> endAt,
        Patch<String> code,
        Patch<String> description) {

    public UpdateCourseCommand(Patch<String> name, Patch<Instant> endAt) {
        this(name, endAt, Patch.absent(), Patch.absent());
    }
}
