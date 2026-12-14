<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { getCourse, joinCourse } from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import { ApiError } from '../../types/api'

/**
 * 学生加入课程页（M2）。
 *
 * 学生通过搜索 / 直链打开未加入课程时，不直接进入课程详情，而是先看到
 * 课程概览和明确的「加入课程」操作；加入成功后跳转课程详情。
 * 已加入的学生访问本页会直接重定向到详情。
 */

const route = useRoute()
const router = useRouter()

const courseId = computed(() => String(route.params.courseId ?? ''))
const course = ref<CourseDetailView | null>(null)
const loading = ref(true)
const errorMessage = ref('')
const joining = ref(false)

const courseDescription = computed(
  () => course.value?.description
    || '本课程以试讲任务为主线，结合 AI 评测与教师评分，把每一次练习变成可回看的证据。',
)
const courseCode = computed(() => course.value?.code || 'COURSE')
const courseWatermark = computed(() => (course.value?.name || '课').slice(0, 1))
const teacherNames = computed(
  () => course.value?.teachers.map((teacher) => teacher.username || teacher.account_id).join('、') || '—',
)
const majorNames = computed(
  () => course.value?.majors.map((major) => major.name || major.id).join('、') || '—',
)
const canJoin = computed(() => course.value?.can_join === true)
const joinHint = computed(() => {
  const value = course.value
  if (!value) {
    return ''
  }
  if (value.ended) {
    return '课程已结束，无法加入。'
  }
  if (value.status === 'archived') {
    return '课程已归档，无法加入。'
  }
  return '当前不可加入该课程。'
})
const statusLabel = computed(() => {
  const value = course.value
  if (!value) {
    return ''
  }
  if (value.status === 'archived') {
    return '已归档'
  }
  return value.ended ? '已结束' : '启用中'
})

function formatDate(value: string | null): string {
  return value ? new Date(value).toLocaleDateString('zh-CN') : '未设置'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const value = await getCourse(courseId.value)
    if (value.joined) {
      await router.replace({ name: 'course-detail', params: { courseId: courseId.value } })
      return
    }
    course.value = value
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '课程加载失败'
  } finally {
    loading.value = false
  }
}

async function join(): Promise<void> {
  if (!course.value || !canJoin.value || joining.value) {
    return
  }
  joining.value = true
  try {
    await joinCourse(courseId.value)
    ElMessage.success('已加入课程')
    await router.replace({ name: 'course-detail', params: { courseId: courseId.value } })
  } catch (error) {
    if (error instanceof ApiError && error.code === 'ALREADY_JOINED') {
      await router.replace({ name: 'course-detail', params: { courseId: courseId.value } })
      return
    }
    ElMessage.error(error instanceof ApiError ? error.message : '加入课程失败')
  } finally {
    joining.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <LoadingState v-if="loading" text="正在加载课程…" />
    <ErrorState
      v-else-if="errorMessage"
      title="课程加载失败"
      :message="errorMessage"
      @retry="load"
    />

    <template v-else-if="course">
      <div class="course-back">
        <router-link to="/courses"><AppIcon name="arrow-left" />课程</router-link>
        <span class="breadcrumb__sep">/</span>
        <span>{{ course.name }}</span>
        <span class="breadcrumb__sep">/</span>
        <span>加入课程</span>
      </div>

      <section class="course-hero">
        <div class="course-hero__main">
          <p class="eyebrow">{{ courseCode }} · {{ formatDate(course.end_at) }} 结课 · 加入课程</p>
          <h1>{{ course.name }}</h1>
          <p class="course-hero__lead">{{ courseDescription }}</p>
          <div class="course-hero__meta">
            <span class="chip"><AppIcon name="users" />{{ course.student_count }} 名学生</span>
            <span class="chip"><AppIcon name="podium" />{{ teacherNames }}</span>
            <span class="chip"><AppIcon name="book-open" />{{ majorNames }}</span>
            <span class="chip"><AppIcon name="calendar" />{{ formatDate(course.end_at) }} 结课</span>
            <span class="chip"><AppIcon name="check-circle" />{{ statusLabel }}</span>
          </div>
        </div>
        <div class="course-hero__side">
          <span class="course-hero__watermark" aria-hidden="true">{{ courseWatermark }}</span>
        </div>
      </section>

      <div class="detail-grid">
        <div class="detail-main">
          <section class="card">
            <div class="card-head">
              <div class="card-head__main">
                <h2 class="card-title">课程说明</h2>
                <p class="card-sub">加入后可在课程详情查看任务、成绩与回放</p>
              </div>
            </div>
            <div class="card-body">
              <dl class="course-info">
                <div class="course-info__row"><dt>专业范围</dt><dd>{{ majorNames }}</dd></div>
                <div class="course-info__row"><dt>老师组</dt><dd>{{ teacherNames }}</dd></div>
                <div class="course-info__row"><dt>学生</dt><dd>{{ course.student_count }} 人</dd></div>
                <div class="course-info__row"><dt>结束日期</dt><dd>{{ formatDate(course.end_at) }}</dd></div>
                <div class="course-info__row"><dt>课程状态</dt><dd>{{ statusLabel }}</dd></div>
              </dl>
            </div>
          </section>
        </div>

        <aside class="aside-stack">
          <section class="aside-card">
            <div class="card-head">
              <div class="card-head__main">
                <p class="eyebrow eyebrow--plain">JOIN COURSE</p>
                <h2 class="card-title">加入课程</h2>
                <p class="card-sub">加入后可开始课程任务</p>
              </div>
            </div>
            <div class="card-body">
              <p class="join-note">
                加入课程后，教师发布的任务会出现在你的任务列表中；已提交的录像与报告仅本人和课程老师组可见。
              </p>
              <div class="join-actions">
                <button
                  type="button"
                  class="btn btn--primary btn--block"
                  :disabled="!canJoin || joining"
                  @click="join"
                >
                  <AppIcon name="plus" />{{ joining ? '加入中…' : '加入课程' }}
                </button>
                <router-link to="/courses" class="btn btn--ghost btn--block btn--sm">
                  返回课程列表
                </router-link>
              </div>
              <p v-if="!canJoin" class="field-hint join-hint">{{ joinHint }}</p>
            </div>
          </section>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped src="../../styles/pages/course-detail.css"></style>

<style scoped>
.join-note {
  margin: 0;
  color: var(--text-2);
  font-size: 11px;
  line-height: 1.75;
}

.join-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 14px;
}

.join-actions .btn--block {
  width: 100%;
}

.join-hint {
  margin: 10px 0 0;
  color: var(--danger);
}
</style>
