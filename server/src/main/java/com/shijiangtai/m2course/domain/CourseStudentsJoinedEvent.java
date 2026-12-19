package com.shijiangtai.m2course.domain;

import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import java.util.List;

/**
 * 学生加入课程集成事件，after-commit 发布；M3 收到后把课程当前已发布任务分配给新加入学生。
 *
 * <p>批量按班级加人合并为一个事件，避免一次请求触发多条重复查询。
 */
public record CourseStudentsJoinedEvent(CourseId courseId, List<AccountId> accountIds) {

    public CourseStudentsJoinedEvent {
        accountIds = List.copyOf(accountIds);
    }
}
