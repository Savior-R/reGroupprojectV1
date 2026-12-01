package com.shijiangtai.m2course.application;

import com.shijiangtai.m2course.application.command.CourseQuery;
import com.shijiangtai.m2course.application.command.CreateCourseCommand;
import com.shijiangtai.m2course.application.command.UpdateCourseCommand;
import com.shijiangtai.m2course.application.view.CourseAuditLogView;
import com.shijiangtai.m2course.application.view.CourseCardView;
import com.shijiangtai.m2course.application.view.CourseDetailView;
import com.shijiangtai.m2course.application.view.TeacherBrief;
import com.shijiangtai.m2course.domain.MajorId;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.CourseId;
import com.shijiangtai.shared.domain.PageResult;
import java.util.Collection;
import java.util.List;

/** 课程用例：创建、编辑、归档 / 恢复、详情、列表。 */
public interface CourseApplicationService {

    /** 建课老师组候选：同校、有效专业与所选专业有交集的教师。 */
    List<TeacherBrief> teacherCandidates(CurrentUser user, Collection<MajorId> majorIds);

    /** 最近课程元数据变更；老师组 / 学生名单读权限可看。 */
    List<CourseAuditLogView> auditLogs(CurrentUser user, CourseId courseId, int limit);

    CourseDetailView create(CurrentUser user, CreateCourseCommand command);

    CourseDetailView update(CurrentUser user, CourseId courseId, UpdateCourseCommand command);

    void archive(CurrentUser user, CourseId courseId);

    void restore(CurrentUser user, CourseId courseId);

    CourseDetailView get(CurrentUser user, CourseId courseId);

    PageResult<CourseCardView> list(CurrentUser user, CourseQuery query);
}
