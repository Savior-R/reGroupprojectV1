package com.shijiangtai.m2course.application;

import com.shijiangtai.m2course.application.command.CourseQuery;
import com.shijiangtai.m2course.application.command.CourseSearchCriteria;
import com.shijiangtai.m2course.application.command.CreateCourseCommand;
import com.shijiangtai.m2course.application.command.UpdateCourseCommand;
import com.shijiangtai.m2course.application.port.CourseAuditLogRepository;
import com.shijiangtai.m2course.application.port.CourseEventPublisher;
import com.shijiangtai.m2course.application.port.CourseMemberRepository;
import com.shijiangtai.m2course.application.port.CourseRepository;
import com.shijiangtai.m2course.application.port.M1DirectoryPort;
import com.shijiangtai.m2course.application.port.M1DirectoryPort.AccountSnapshot;
import com.shijiangtai.m2course.application.port.M1DirectoryPort.MajorSnapshot;
import com.shijiangtai.m2course.application.view.CourseAuditLogView;
import com.shijiangtai.m2course.application.view.CourseCardView;
import com.shijiangtai.m2course.application.view.CourseDetailView;
import com.shijiangtai.m2course.application.view.MajorBrief;
import com.shijiangtai.m2course.application.view.TeacherBrief;
import com.shijiangtai.m2course.domain.Course;
import com.shijiangtai.m2course.domain.CourseArchivedEvent;
import com.shijiangtai.m2course.domain.CoursePolicy;
import com.shijiangtai.m2course.domain.CourseStatus;
import com.shijiangtai.m2course.domain.CourseTeacher;
import com.shijiangtai.m2course.domain.MajorId;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.PageResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 课程用例实现。
 *
 * <p>权限：学生只看本校专业范围内的启用课程；教师本校只读、本组可管理；管理员本校可管不可建；
 * 跨校一律 403。状态矩阵见 {@link CoursePolicy}。
 */
@Service
public class CourseApplicationServiceImpl implements CourseApplicationService {

    private static final Logger log = LoggerFactory.getLogger(CourseApplicationServiceImpl.class);

    private final CourseRepository courseRepository;
    private final CourseMemberRepository memberRepository;
    private final M1DirectoryPort directory;
    private final CourseEventPublisher eventPublisher;
    private final ClockProvider clock;
    private final IdGenerator idGenerator;
    private final CourseAuditLogRepository auditLogRepository;

    public CourseApplicationServiceImpl(
            CourseRepository courseRepository,
            CourseMemberRepository memberRepository,
            M1DirectoryPort directory,
            CourseEventPublisher eventPublisher,
            ClockProvider clock,
            IdGenerator idGenerator,
            CourseAuditLogRepository auditLogRepository) {
        this.courseRepository = courseRepository;
        this.memberRepository = memberRepository;
        this.directory = directory;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.auditLogRepository = auditLogRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TeacherBrief> teacherCandidates(
            CurrentUser user, Collection<MajorId> majorIds) {
        if (user.type() != AccountType.TEACHER && user.type() != AccountType.ADMIN) {
            throw new DomainException(ErrorCode.ROLE_NOT_ALLOWED, "仅教师或管理员可查看教师候选");
        }
        if (majorIds == null || majorIds.isEmpty()) {
            return List.of();
        }
        Set<MajorId> unique = new LinkedHashSet<>(majorIds);
        return directory.findTeachersByMajors(user.schoolId(), unique).stream()
                .map(account -> new TeacherBrief(account.id().value(), account.username()))
                .toList();
    }

    @Override
    @Transactional
    public CourseDetailView create(CurrentUser user, CreateCourseCommand command) {
        CoursePolicy.requireCanCreate(user);
        Instant now = clock.now();
        CoursePolicy.requireMajorSelection(command.majorIds());
        CoursePolicy.requireValidEndAt(command.endAt(), now);
        Set<MajorId> majorIds = new LinkedHashSet<>(command.majorIds());

        validateMajorsForCreate(user, majorIds);

        String name = CoursePolicy.normalizeName(command.name());
        if (courseRepository.existsNameInSchool(user.schoolId(), name)) {
            throw new DomainException(ErrorCode.COURSE_NAME_TAKEN, "课程名称在本校已存在");
        }
        String code = CoursePolicy.normalizeCode(command.code());
        if (code != null && courseRepository.existsCodeInSchool(user.schoolId(), code)) {
            throw new DomainException(ErrorCode.COURSE_CODE_TAKEN, "课程编码在本校已存在");
        }

        Course course = Course.create(
                new CourseId(idGenerator.nextId()),
                user.schoolId(),
                user.accountId(),
                name,
                code,
                CoursePolicy.normalizeDescription(command.description()),
                majorIds,
                command.endAt(),
                now);
        addInitialTeachers(course, command.teacherIds(), user, now);
        try {
            courseRepository.save(course);
        } catch (DataIntegrityViolationException exception) {
            // 并发建课绕过预检时，由唯一约束兜底转为 409。
            if (code != null) {
                throw new DomainException(ErrorCode.COURSE_CODE_TAKEN, "课程编码在本校已存在");
            }
            throw new DomainException(ErrorCode.COURSE_NAME_TAKEN, "课程名称在本校已存在");
        }
        auditLogRepository.record(
                course.id(), user.accountId(), "COURSE_CREATED",
                "创建课程「" + course.name() + "」", now);
        log.info("课程创建成功 course_id={} school_id={} account_id={} major_count={}",
                course.id().value(), user.schoolId().value(), user.accountId().value(),
                majorIds.size());
        return toDetail(user, course, now);
    }

    @Override
    @Transactional
    public CourseDetailView update(CurrentUser user, CourseId courseId, UpdateCourseCommand command) {
        Instant now = clock.now();
        Course course = loadCourseForUpdate(courseId);
        CoursePolicy.requireManageRight(user, course);
        CoursePolicy.requireEditable(course, now);

        if (command.name().present()) {
            String name = CoursePolicy.normalizeName(command.name().value());
            if (!name.equals(course.name()) && courseRepository.existsNameInSchool(course.schoolId(), name)) {
                throw new DomainException(ErrorCode.COURSE_NAME_TAKEN, "课程名称在本校已存在");
            }
            course.rename(name, now);
        }
        if (command.code().present()) {
            String code = CoursePolicy.normalizeCode(command.code().value());
            if (code != null && !code.equals(course.code())
                    && courseRepository.existsCodeInSchool(course.schoolId(), code)) {
                throw new DomainException(ErrorCode.COURSE_CODE_TAKEN, "课程编码在本校已存在");
            }
            course.changeCode(code, now);
        }
        if (command.description().present()) {
            course.changeDescription(command.description().value(), now);
        }
        if (command.endAt().present()) {
            course.changeEndAt(command.endAt().value(), now);
        }
        try {
            courseRepository.save(course);
        } catch (DataIntegrityViolationException exception) {
            if (command.code().present()) {
                throw new DomainException(ErrorCode.COURSE_CODE_TAKEN, "课程编码在本校已存在");
            }
            throw new DomainException(ErrorCode.COURSE_NAME_TAKEN, "课程名称在本校已存在");
        }
        List<String> changed = new ArrayList<>();
        if (command.name().present()) {
            changed.add("名称");
        }
        if (command.code().present()) {
            changed.add("编码");
        }
        if (command.description().present()) {
            changed.add("简介");
        }
        if (command.endAt().present()) {
            changed.add("结束日期");
        }
        if (!changed.isEmpty()) {
            auditLogRepository.record(
                    course.id(), user.accountId(), "COURSE_UPDATED",
                    "修改课程" + String.join(" / ", changed), now);
        }
        log.info("课程更新成功 course_id={} account_id={} changed_fields={}",
                course.id().value(), user.accountId().value(), changed);
        return toDetail(user, course, now);
    }

    @Override
    @Transactional
    public void archive(CurrentUser user, CourseId courseId) {
        CoursePolicy.requireAdmin(user);
        Course course = loadCourseForUpdate(courseId);
        CoursePolicy.requireSameSchool(user, course.schoolId());
        if (course.isArchived()) {
            return;
        }
        Instant now = clock.now();
        course.archive(now);
        courseRepository.save(course);
        auditLogRepository.record(
                course.id(), user.accountId(), "COURSE_ARCHIVED",
                "归档课程「" + course.name() + "」", now);
        eventPublisher.publishAfterCommit(new CourseArchivedEvent(course.id()));
        log.info("课程归档成功 course_id={} account_id={}",
                course.id().value(), user.accountId().value());
    }

    @Override
    @Transactional
    public void restore(CurrentUser user, CourseId courseId) {
        CoursePolicy.requireAdmin(user);
        Course course = loadCourseForUpdate(courseId);
        CoursePolicy.requireSameSchool(user, course.schoolId());
        if (!course.isArchived()) {
            return;
        }
        Instant now = clock.now();
        course.restoreToActive(now);
        courseRepository.save(course);
        auditLogRepository.record(
                course.id(), user.accountId(), "COURSE_RESTORED",
                "恢复课程「" + course.name() + "」", now);
        log.info("课程恢复成功 course_id={} account_id={}",
                course.id().value(), user.accountId().value());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CourseAuditLogView> auditLogs(
            CurrentUser user, CourseId courseId, int limit) {
        Course course = loadCourse(courseId);
        CoursePolicy.requireMembersReadRight(user, course);
        return auditLogRepository.findRecent(courseId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseDetailView get(CurrentUser user, CourseId courseId) {
        Instant now = clock.now();
        Course course = loadCourse(courseId);
        CoursePolicy.requireCourseReadRight(user, course);
        if (user.type() == AccountType.STUDENT && course.isArchived()) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "课程不存在");
        }
        return toDetail(user, course, now);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<CourseCardView> list(CurrentUser user, CourseQuery rawQuery) {
        CourseQuery query = rawQuery.normalized();
        Instant now = clock.now();
        StatusFilter filter = parseStatus(query.status());

        CourseSearchCriteria criteria;
        switch (user.type()) {
            case STUDENT -> {
                // scope=joined / mine：学生「我的课程」只查自己的有效课程关系，
                // 不扫描全校课程；不传 scope 时仍返回本校启用课程用于发现。
                boolean joinedOnly = "joined".equalsIgnoreCase(query.scope())
                        || "mine".equalsIgnoreCase(query.scope());
                criteria = new CourseSearchCriteria(
                        user.schoolId(), query.keyword(), false, CourseStatus.ACTIVE, null,
                        null, null, joinedOnly ? user.accountId() : null,
                        query.page(), query.size());
            }
            // 教师课程列表只返回自己所在的课程；scope 仅保留为旧客户端兼容参数，
            // 不再允许教师通过 scope=all 查看全校课程。
            case TEACHER -> criteria = new CourseSearchCriteria(
                    user.schoolId(), query.keyword(), false, filter.status(), filter.ended(),
                    user.accountId(), null, null, query.page(), query.size());
            case ADMIN -> criteria = new CourseSearchCriteria(
                    user.schoolId(), query.keyword(), true, filter.status(), filter.ended(),
                    null, null, null, query.page(), query.size());
            default -> throw new DomainException(ErrorCode.FORBIDDEN, "不支持的角色");
        }

        List<Course> courses = courseRepository.search(criteria);
        long total = courseRepository.count(criteria);
        if (courses.isEmpty()) {
            return new PageResult<>(List.of(), total, query.page(), query.size());
        }

        List<CourseId> courseIds = courses.stream().map(Course::id).toList();
        Map<CourseId, Long> studentCounts = memberRepository.countActiveStudents(courseIds);
        Map<AccountId, String> teacherNames = accountNames(courses.stream()
                .flatMap(course -> course.activeTeachers().stream())
                .map(CourseTeacher::accountId)
                .toList());
        Map<MajorId, String> majorNames = majorNames(courses.stream()
                .flatMap(course -> course.majorIds().stream())
                .toList());
        Set<CourseId> joinedCourses = user.type() == AccountType.STUDENT
                ? memberRepository.findActiveCourseIds(user.accountId(), courseIds)
                : Set.of();

        List<CourseCardView> items = courses.stream()
                .map(course -> toCard(user, course, now, studentCounts, teacherNames, majorNames, joinedCourses))
                .toList();
        return new PageResult<>(items, total, query.page(), query.size());
    }

    private void validateMajorsForCreate(CurrentUser user, Set<MajorId> majorIds) {
        List<MajorSnapshot> majors = directory.findMajors(majorIds);
        Map<MajorId, MajorSnapshot> byId = majors.stream()
                .collect(Collectors.toMap(MajorSnapshot::id, Function.identity(), (left, right) -> left));
        for (MajorId majorId : majorIds) {
            MajorSnapshot major = byId.get(majorId);
            if (major == null) {
                throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "专业不存在");
            }
            if (!major.schoolId().equals(user.schoolId())) {
                throw new DomainException(ErrorCode.CROSS_SCHOOL_ACCESS, "所选专业不属于本校");
            }
            if (!major.active()) {
                throw new DomainException(ErrorCode.MAJOR_DISABLED, "所选专业已停用");
            }
        }
        Set<MajorId> teacherMajors = Set.copyOf(directory.activeMajorIds(user.accountId()));
        if (!teacherMajors.containsAll(majorIds)) {
            throw new DomainException(ErrorCode.COURSE_MAJOR_MISMATCH, "所选专业超出本人专业范围");
        }
    }

    /** Adds the optional initial teacher group selected on the create page. */
    private void addInitialTeachers(
            Course course, List<AccountId> teacherIds, CurrentUser user, Instant now) {
        if (teacherIds == null || teacherIds.isEmpty()) {
            return;
        }
        Set<AccountId> unique = new LinkedHashSet<>(teacherIds);
        unique.remove(user.accountId());
        for (AccountId teacherId : unique) {
            if (teacherId == null) {
                continue;
            }
            AccountSnapshot account = directory.findAccount(teacherId)
                    .orElseThrow(() -> new DomainException(
                            ErrorCode.RESOURCE_NOT_FOUND, "教师账号不存在"));
            if (account.type() != AccountType.TEACHER) {
                throw new DomainException(ErrorCode.VALIDATION_ERROR, "该账号不是教师");
            }
            if (account.schoolId() == null || !account.schoolId().equals(user.schoolId())) {
                throw new DomainException(ErrorCode.CROSS_SCHOOL_ACCESS, "不能添加其他学校的教师");
            }
            Set<MajorId> teacherMajors = Set.copyOf(directory.activeMajorIds(teacherId));
            if (!course.coversAnyMajor(teacherMajors)) {
                throw new DomainException(
                        ErrorCode.COURSE_MAJOR_MISMATCH, "该教师专业与课程专业范围无交集");
            }
            course.addTeacher(teacherId, now);
        }
    }

    private Course loadCourse(CourseId courseId) {
        return courseRepository.findById(courseId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "课程不存在"));
    }

    /** 状态变更（编辑 / 归档 / 恢复）需要课程行锁，避免并发丢失更新。 */
    private Course loadCourseForUpdate(CourseId courseId) {
        return courseRepository.findByIdForUpdate(courseId)
                .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "课程不存在"));
    }

    private CourseCardView toCard(
            CurrentUser user,
            Course course,
            Instant now,
            Map<CourseId, Long> studentCounts,
            Map<AccountId, String> teacherNames,
            Map<MajorId, String> majorNames,
            Set<CourseId> joinedCourses) {
        return new CourseCardView(
                course.id().value(),
                course.name(),
                course.code(),
                course.description(),
                course.status().name().toLowerCase(java.util.Locale.ROOT),
                course.isEnded(now),
                course.endAt(),
                briefs(course.majorIds(), majorNames),
                course.activeTeachers().stream()
                        .map(teacher -> new TeacherBrief(
                                teacher.accountId().value(),
                                teacherNames.getOrDefault(teacher.accountId(), "")))
                        .toList(),
                studentCounts.getOrDefault(course.id(), 0L),
                joinedCourses.contains(course.id()),
                canManage(user, course));
    }

    private CourseDetailView toDetail(CurrentUser user, Course course, Instant now) {
        List<TeacherBrief> teachers = course.activeTeachers().stream()
                .map(teacher -> new TeacherBrief(
                        teacher.accountId().value(),
                        accountNames(List.of(teacher.accountId())).getOrDefault(teacher.accountId(), "")))
                .toList();
        long studentCount = memberRepository.countActiveStudents(List.of(course.id()))
                .getOrDefault(course.id(), 0L);
        boolean joined = user.type() == AccountType.STUDENT
                && memberRepository.hasActiveStudent(course.id(), user.accountId());
        boolean open = !course.isArchived() && !course.isEnded(now);
        boolean studentVisible = user.type() == AccountType.STUDENT && !course.isArchived();
        return new CourseDetailView(
                course.id().value(),
                course.name(),
                course.code(),
                course.description(),
                course.schoolId().value(),
                course.createdBy().value(),
                course.status().name().toLowerCase(java.util.Locale.ROOT),
                course.isEnded(now),
                course.endAt(),
                course.archivedAt(),
                course.createdAt(),
                briefs(course.majorIds(), majorNames(course.majorIds())),
                teachers,
                studentCount,
                joined,
                canManage(user, course),
                studentVisible && open && !joined,
                joined && open,
                user.type() == AccountType.ADMIN && !course.isArchived(),
                user.type() == AccountType.ADMIN && course.isArchived());
    }

    private boolean canManage(CurrentUser user, Course course) {
        if (user.type() == AccountType.ADMIN) {
            return user.schoolId().equals(course.schoolId());
        }
        return user.type() == AccountType.TEACHER && course.hasActiveTeacher(user.accountId());
    }

    private List<MajorBrief> briefs(Collection<MajorId> majorIds, Map<MajorId, String> names) {
        return majorIds.stream()
                .map(majorId -> new MajorBrief(majorId.value(), names.getOrDefault(majorId, "")))
                .toList();
    }

    private Map<MajorId, String> majorNames(Collection<MajorId> majorIds) {
        if (majorIds.isEmpty()) {
            return Map.of();
        }
        return directory.findMajors(new LinkedHashSet<>(majorIds)).stream()
                .collect(Collectors.toMap(MajorSnapshot::id, MajorSnapshot::name, (left, right) -> left));
    }

    private Map<AccountId, String> accountNames(Collection<AccountId> accountIds) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        return directory.findAccounts(new LinkedHashSet<>(accountIds)).stream()
                .collect(Collectors.toMap(AccountSnapshot::id, AccountSnapshot::username, (left, right) -> left));
    }

    /**
     * 状态筛选：active=启用中、ended=已结束、archived=已归档；空值不限。
     */
    private StatusFilter parseStatus(String status) {
        if (status == null) {
            return new StatusFilter(null, null);
        }
        return switch (status.toLowerCase(java.util.Locale.ROOT)) {
            case "active" -> new StatusFilter(CourseStatus.ACTIVE, Boolean.FALSE);
            case "ended" -> new StatusFilter(CourseStatus.ACTIVE, Boolean.TRUE);
            case "archived" -> new StatusFilter(CourseStatus.ARCHIVED, null);
            default -> throw new DomainException(
                    ErrorCode.VALIDATION_ERROR, "status 只支持 active / ended / archived");
        };
    }

    private record StatusFilter(CourseStatus status, Boolean ended) {
    }
}
