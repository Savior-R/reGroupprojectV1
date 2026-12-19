package com.shijiangtai.m1auth.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 系统管理员数据大屏视图（20 §3）。
 *
 * <p>只返回跨校聚合统计，不包含学生 / 教师 / 学校管理员的个人信息。
 */
public record SystemDashboardView(
        Instant generatedAt,
        int days,
        Counts counts,
        Trends trends,
        List<MetricItem> accountsByRole,
        List<MetricItem> tasksByMode,
        List<MetricItem> evaluationsByStatus,
        List<SchoolRanking> topSchools) {

    public record Counts(
            long schools,
            long accounts,
            long students,
            long teachers,
            long schoolAdmins,
            long systemAdmins,
            long courses,
            long activeCourses,
            long archivedCourses,
            long tasks,
            long publishedTasks,
            long closedTasks,
            long sessions,
            long submissions,
            long evaluations,
            long evaluationsCompleted,
            long evaluationsPartial,
            long evaluationsFailed,
            long evaluationsPending,
            long trainingRecords,
            long questions) {
    }

    public record Trends(
            List<String> labels,
            List<Long> accounts,
            List<Long> courses,
            List<Long> submissions,
            List<Long> evaluations) {
    }

    /** key 为稳定英文标识（角色 / 任务模式 / 评测状态），前端映射中文展示名。 */
    public record MetricItem(String key, long value) {
    }

    public record SchoolRanking(
            UUID schoolId,
            String schoolName,
            long accounts,
            long courses,
            long submissions) {
    }
}
