<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppDrawer from '../../components/common/AppDrawer.vue'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import { listCourses } from '../../api/courses'
import type { CourseCardView } from '../../api/courses'
import {
  deleteMyTemplate,
  listMyTemplates,
  listPublications,
  publishTemplate,
} from './api'
import {
  formatDateTime,
  formatSeconds,
  levelLabel,
  sourceLabel,
  templateStatusLabel,
} from './format'
import type { TrainingLevel, TrainingTemplateSummary } from './types'

/** Teacher personal template list (08 §12.9); no archive / usage / student data. */

const router = useRouter()
const templates = ref<TrainingTemplateSummary[]>([])
const loading = ref(true)
const errorMessage = ref('')
const levelFilter = ref<TrainingLevel | ''>('')
const keyword = ref('')

const publishVisible = ref(false)
const publishingTemplate = ref<TrainingTemplateSummary | null>(null)
const publishCourses = ref<CourseCardView[]>([])
const publishedCourseIds = ref<Set<string>>(new Set())
const selectedCourseIds = ref<string[]>([])
const publishLoading = ref(false)
const publishing = ref(false)
const publishError = ref('')
const deleteOpen = ref(false)
const deleteTarget = ref<TrainingTemplateSummary | null>(null)

const activeCount = computed(() => templates.value.filter((item) => item.status === 'active').length)
const filteredTemplates = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  if (!query) {
    return templates.value
  }
  return templates.value.filter((item) =>
    [item.name, item.topic].some((field) => field.toLowerCase().includes(query)),
  )
})
const availableCourses = computed(() =>
  publishCourses.value.filter(
    (course) =>
      course.status === 'active' && !course.ended && course.can_manage
        && !publishedCourseIds.value.has(course.id),
  ),
)

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const page = await listMyTemplates({
      role: 'teacher',
      level: levelFilter.value || undefined,
      status: 'active',
      page: 1,
      size: 50,
    })
    templates.value = page.items
  } catch (error) {
    errorMessage.value = errorText(error, '模板列表加载失败，请重试。')
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  void router.push({ name: 'teacher-training-template-new' })
}

function openDetail(template: TrainingTemplateSummary): void {
  void router.push({
    name: 'teacher-training-template-detail',
    params: { templateId: template.template_id },
  })
}

function removeTemplate(template: TrainingTemplateSummary): void {
  deleteTarget.value = template
  deleteOpen.value = true
}

async function confirmRemove(): Promise<void> {
  const target = deleteTarget.value
  if (!target) {
    return
  }
  try {
    await deleteMyTemplate(target.template_id)
    ElMessage.success('模板已删除')
    deleteOpen.value = false
    deleteTarget.value = null
    await load()
  } catch (error) {
    errorMessage.value = errorText(error, '删除失败，请重试。')
  }
}

async function openPublish(template: TrainingTemplateSummary): Promise<void> {
  publishingTemplate.value = template
  publishVisible.value = true
  publishError.value = ''
  selectedCourseIds.value = []
  publishLoading.value = true
  try {
    const [coursePage, publicationPage] = await Promise.all([
      listCourses({ scope: 'mine', status: 'active', page: 1, size: 100 }),
      listPublications({ templateId: template.template_id, status: 'published', size: 100 }),
    ])
    publishCourses.value = coursePage.items
    publishedCourseIds.value = new Set(
      publicationPage.items.map((publication) => publication.course_id),
    )
  } catch (error) {
    publishError.value = errorText(error, '课程列表加载失败。')
  } finally {
    publishLoading.value = false
  }
}

async function publishSelected(): Promise<void> {
  const template = publishingTemplate.value
  if (!template) {
    return
  }
  if (selectedCourseIds.value.length === 0) {
    publishError.value = '请选择至少一个目标课程。'
    return
  }
  publishing.value = true
  publishError.value = ''
  const failed: string[] = []
  for (const courseId of selectedCourseIds.value) {
    try {
      await publishTemplate(template.template_id, courseId)
    } catch (error) {
      failed.push(errorText(error, '发布失败'))
    }
  }
  publishing.value = false
  if (failed.length > 0) {
    publishError.value = failed.join('；')
    return
  }
  ElMessage.success('模板已发布')
  publishVisible.value = false
  await load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING TEMPLATES / 训练模板</p>
        <h1 class="page-title">训练模板</h1>
        <p class="page-lead">
          个人模板库 {{ activeCount }} / 30；发布到课程后学生可见，下架后不可用。
          已发布的课程在目标课程结束或教师被移出时自动下架。
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--primary" @click="openCreate">
          <AppIcon name="plus" />新建模板
        </button>
      </div>
    </header>

    <div class="stat-strip teacher-template-stat-strip">
      <div class="stat">
        <div class="stat__label">活跃模板</div>
        <div class="stat__value">{{ activeCount }} <small>/ 30</small></div>
        <div class="stat__meta">个人模板库上限 30</div>
      </div>
      <div class="stat">
        <div class="stat__label">已发布课程</div>
        <div class="stat__value">{{ templates.reduce((sum, item) => sum + item.published_course_count, 0) }}</div>
        <div class="stat__meta">跨模板合计</div>
      </div>
      <div class="stat">
        <div class="stat__label">进阶模板</div>
        <div class="stat__value">{{ templates.filter((item) => item.training_level === 'progressive').length }}</div>
        <div class="stat__meta">当前列表</div>
      </div>
      <div class="stat">
        <div class="stat__label">模拟考核</div>
        <div class="stat__value">{{ templates.filter((item) => item.training_level === 'mock_exam').length }}</div>
        <div class="stat__meta">当前列表</div>
      </div>
    </div>

    <ErrorState v-if="errorMessage" title="模板列表加载失败" :message="errorMessage" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载训练模板…" />

    <div v-else class="teacher-template-layout">
      <div>
        <div class="grading-toolbar teacher-template-toolbar">
          <label class="input-affix template-search">
            <AppIcon name="search" />
            <input v-model="keyword" class="input" type="search" placeholder="搜索模板 / 课题" aria-label="搜索模板">
          </label>
          <select v-model="levelFilter" class="select template-level-filter" aria-label="档位" @change="load">
            <option value="">全部档位</option>
            <option value="progressive">进阶</option>
            <option value="mock_exam">模拟考核</option>
          </select>
          <span class="grading-toolbar__spacer"></span>
          <span class="field-hint">按最近更新排序</span>
        </div>

        <div class="card">
          <EmptyState v-if="filteredTemplates.length === 0" description="还没有训练模板">
            <button type="button" class="btn btn--primary btn--sm" @click="openCreate">从零创建</button>
          </EmptyState>
          <template v-else>
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr><th>模板</th><th>档位</th><th>课题</th><th>状态</th><th>发布课程</th><th>更新时间</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="template in filteredTemplates" :key="template.template_id">
                    <td>
                      <div class="template-name">
                        <span class="template-name__mark" :class="{ 'template-name__mark--gold': template.training_level === 'mock_exam' }">
                          {{ template.name.slice(0, 1) }}
                        </span>
                        <div class="template-name__main">
                          <strong>{{ template.name }}</strong>
                          <span>{{ sourceLabel(template.source_type) }} · {{ formatSeconds(template.duration_seconds) }} · {{ template.virtual_student_count }} 人</span>
                        </div>
                      </div>
                    </td>
                    <td><span class="level-tag" :class="{ 'level-tag--gold': template.training_level === 'mock_exam' }">{{ levelLabel(template.training_level) }}</span></td>
                    <td>{{ template.topic }}</td>
                    <td><span class="badge badge--success">{{ templateStatusLabel(template.status) }}</span></td>
                    <td><span class="publish-count"><AppIcon name="book" />{{ template.published_course_count }} 门课程</span></td>
                    <td class="xs faint">{{ formatDateTime(template.updated_at) }}</td>
                    <td class="actions">
                      <button type="button" class="btn btn--secondary btn--xs" @click="openDetail(template)">查看</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="openPublish(template)">发布</button>
                      <button type="button" class="btn btn--ghost btn--xs action-danger" @click="removeTemplate(template)">删除</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ filteredTemplates.length }} 个模板 · 显示 1—{{ filteredTemplates.length }}</span>
            </div>
          </template>
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">模板额度</h2>
              <p class="card-sub">active 模板上限 30</p>
            </div>
            <span class="badge">{{ activeCount }} / 30</span>
          </div>
          <div class="card-body">
            <div class="quota-head"><span>已使用</span><strong>{{ activeCount }} / 30</strong></div>
            <p class="field-hint quota-note">创建、复制共用同一额度；模板上限 30 个。</p>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">发布概览</h2>
              <p class="card-sub">学生可见的课程</p>
            </div>
            <span class="badge badge--success">{{ templates.reduce((sum, item) => sum + item.published_course_count, 0) }}</span>
          </div>
          <div class="card-body">
            <div class="publish-list">
              <div v-for="template in templates.filter((item) => item.published_course_count > 0).slice(0, 3)" :key="template.template_id" class="publish-item">
                <span class="avatar avatar--sm avatar--cinnabar">{{ template.name.slice(0, 1) }}</span>
                <div class="publish-item__main">
                  <strong>{{ template.name }}</strong>
                  <span>{{ template.published_course_count }} 门课程 · 更新 {{ formatDateTime(template.updated_at) }}</span>
                </div>
                <span class="badge badge--success">published</span>
              </div>
              <span v-if="templates.every((item) => item.published_course_count === 0)" class="field-hint">
                暂无已发布课程；发布后学生可在训练首页看到。
              </span>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main"><h2 class="card-title">模板说明</h2></div>
          </div>
          <div class="card-body">
            <div class="template-notes">
              <span>· 教师模板发布到课程后，学生可在训练首页看到并复制到自己的模板。</span>
              <span>· 已发布模板的配置只读；先下架再编辑。</span>
              <span>· 目标课程归档或教师被移出课程时，发布自动下架。</span>
            </div>
            <router-link to="/teacher/courses" class="btn btn--secondary btn--block btn--sm template-note-action">
              用模板新建任务
            </router-link>
          </div>
        </section>
      </aside>
    </div>

    <AppDrawer
      v-model="publishVisible"
      :title="`发布「${publishingTemplate?.name ?? ''}」`"
      :subtitle="publishingTemplate ? `${levelLabel(publishingTemplate.training_level)} · ${publishingTemplate.virtual_student_count} 名学生` : ''"
    >
      <div class="alert alert--info">
        <AppIcon name="info" />
        <div><span>学生只能在目标课程中看到模板；不显示参考材料、权重与教师备注。</span></div>
      </div>
      <div v-if="publishError" class="alert alert--danger drawer-alert">
        <AppIcon name="alert-triangle" /><div>{{ publishError }}</div>
      </div>
      <LoadingState v-if="publishLoading" text="课程加载中…" inline />
      <EmptyState v-else-if="availableCourses.length === 0" description="没有可发布的目标课程；已发布的课程不会重复出现。" icon="book" />
      <div v-else class="course-check-list">
        <label v-for="course in availableCourses" :key="course.id" class="course-check">
          <input v-model="selectedCourseIds" type="checkbox" :value="course.id" hidden>
          <span class="check-box"><AppIcon name="check" /></span>
          <div class="course-check__main">
            <strong>{{ course.name }}</strong>
            <span>{{ course.student_count }} 名在课学生</span>
          </div>
          <span class="badge badge--outline">未发布</span>
        </label>
      </div>
      <p class="field-hint drawer-hint">
        发布后学生可在训练首页看到并复制；模板配置锁定，需先下架再编辑。目标课程归档、你被移出课程或模板被删除时，发布会自动下架。
      </p>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="publishVisible = false">取消</button>
        <button
          type="button"
          class="btn btn--primary"
          :disabled="publishing || publishLoading || availableCourses.length === 0"
          @click="publishSelected"
        >
          {{ publishing ? '发布中…' : '保存发布' }}
        </button>
      </template>
    </AppDrawer>

    <AppModal
      v-model="deleteOpen"
      title="删除训练模板"
      subtitle="已发布模板会先下架；关联任务使用发布时快照。"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>
          删除「<strong>{{ deleteTarget?.name }}</strong>」后，模板会从个人模板库移除；已发布到课程的模板会先下架，学生端不再显示。该模板关联的训练记录、录像 / 报告与参考材料会一并清理；学生副本与关联任务快照不受影响。此操作不可撤销。
        </div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteOpen = false">取消</button>
        <button type="button" class="btn btn--danger-solid" @click="confirmRemove">删除模板</button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/teacher-training.css"></style>

<style scoped>
.teacher-template-stat-strip {
  margin-bottom: 22px;
}

.teacher-template-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 24px;
  align-items: start;
}

.teacher-template-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
}

.template-search {
  flex: 1;
  max-width: 300px;
}

.template-level-filter {
  width: 140px;
}

.grading-toolbar__spacer {
  flex: 1;
}

.quota-note {
  margin-top: 10px;
  line-height: 1.6;
}

.template-notes {
  display: grid;
  gap: 7px;
  color: var(--text-3);
  font-size: 9px;
  line-height: 1.6;
}

.template-note-action {
  margin-top: 12px;
}

.drawer-alert {
  margin-top: 12px;
}

.drawer-hint {
  margin-top: 14px;
}

.action-danger {
  color: var(--danger);
}

@media (max-width: 1080px) {
  .teacher-template-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
