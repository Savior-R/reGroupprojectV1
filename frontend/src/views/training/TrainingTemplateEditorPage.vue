<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import { listCourses } from '../../api/courses'
import type { CourseCardView } from '../../api/courses'
import {
  copyTemplateFromPublication,
  createMyTemplate,
  deleteMyTemplate,
  deleteTrainingMaterial,
  getMyTemplate,
  getStudentTemplate,
  listPublications,
  publishTemplate,
  unpublishPublication,
  updateMyTemplate,
  uploadTemplateMaterial,
} from './api'
import {
  dimensionLabel,
  formatDateTime,
  formatDuration,
  formatSeconds,
  levelLabel,
  sourceLabel,
  unpublishReasonLabel,
} from './format'
import { defaultStudents, fromWireStudents, toWireStudent } from './students'
import VirtualStudentEditor from './components/VirtualStudentEditor.vue'
import type {
  EditableStudent,
  TrainingLevel,
  TrainingMaterialRef,
  TrainingMaterialView,
  TrainingPublicationView,
  StudentTemplateDetail,
  TrainingTemplateDetail,
  TrainingTemplateLinkedTask,
} from './types'

/** Personal template create / edit (08 §12.3, §12.9). Shared by the student and teacher routes. */

const route = useRoute()
const router = useRouter()

const DIMENSION_KEYS = ['content', 'expression', 'interaction', 'board', 'time'] as const

const isTeacher = computed(() => route.path.startsWith('/teacher'))
const templateId = computed(() => String(route.params.templateId ?? ''))
const isNew = computed(() => templateId.value === '')
const copyFromPublicationId = computed(() => {
  if (!isNew.value || route.query.source !== 'copy') {
    return ''
  }
  return typeof route.query.from === 'string' ? route.query.from : ''
})
const isCopyMode = computed(() => copyFromPublicationId.value !== '')

const template = ref<TrainingTemplateDetail | null>(null)
const copySource = ref<StudentTemplateDetail | null>(null)
const loading = ref(!isNew.value || isCopyMode.value)
const saving = ref(false)
const uploading = ref(false)
const errorMessage = ref('')
const deleteOpen = ref(false)

const name = ref('')
const level = ref<TrainingLevel>('progressive')
const topic = ref('')
const textbookVersion = ref('')
const recommendedMinutes = ref(15)
const maxMinutes = ref(20)
const weights = ref<Record<string, number>>(defaultWeights())
const students = ref<EditableStudent[]>(defaultStudents())
const configLocked = ref(false)

const existingMaterial = ref<TrainingMaterialRef | null>(null)
const uploadedMaterial = ref<TrainingMaterialView | null>(null)
const removeMaterialFlag = ref(false)

const publications = ref<TrainingPublicationView[]>([])
const linkedTasks = ref<TrainingTemplateLinkedTask[]>([])
const publishVisible = ref(false)
const publishing = ref(false)
const publishError = ref('')
const courses = ref<CourseCardView[]>([])
const selectedCourseIds = ref<string[]>([])

const ownerRole = computed(() => template.value?.owner_role ?? (isTeacher.value ? 'teacher' : 'student'))
const backTarget = computed(() =>
  isTeacher.value ? '/teacher/training/templates' : '/student/training',
)
const currentMaterialName = computed(() => {
  if (uploadedMaterial.value) {
    return uploadedMaterial.value.filename
  }
  if (existingMaterial.value && !removeMaterialFlag.value) {
    return existingMaterial.value.filename
  }
  return ''
})
const weightTotal = computed(() =>
  DIMENSION_KEYS.reduce((total, key) => total + (weights.value[key] ?? 0), 0),
)
const publishedCourses = computed(() =>
  new Set(
    publications.value
      .filter((publication) => publication.status === 'published')
      .map((publication) => publication.course_id),
  ),
)
const publishableCourses = computed(() =>
  courses.value.filter(
    (course) =>
      course.status === 'active' && !course.ended && course.can_manage
        && !publishedCourses.value.has(course.id),
  ),
)

function defaultWeights(): Record<string, number> {
  return { content: 30, expression: 20, interaction: 20, board: 15, time: 15 }
}

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

function fillForm(detail: TrainingTemplateDetail): void {
  template.value = detail
  name.value = detail.name
  level.value = detail.training_level
  topic.value = detail.topic
  textbookVersion.value = detail.textbook_version ?? ''
  recommendedMinutes.value = Math.round(detail.duration.recommended_seconds / 60)
  maxMinutes.value = Math.round(detail.duration.max_seconds / 60)
  weights.value = { ...defaultWeights(), ...detail.weights }
  students.value = fromWireStudents(detail.virtual_students)
  configLocked.value = detail.config_locked
  existingMaterial.value = detail.reference_material
  linkedTasks.value = detail.linked_tasks ?? []
  uploadedMaterial.value = null
  removeMaterialFlag.value = false
}

async function load(): Promise<void> {
  if (isCopyMode.value) {
    loading.value = true
    errorMessage.value = ''
    try {
      const source = await getStudentTemplate(copyFromPublicationId.value)
      copySource.value = source
      name.value = `${source.name}（我的副本）`
      level.value = source.training_level
      topic.value = source.topic
      students.value = fromWireStudents(source.virtual_students)
    } catch (error) {
      errorMessage.value = errorText(error, '教师发布模板加载失败，请重试。')
    } finally {
      loading.value = false
    }
    return
  }
  if (isNew.value) {
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    const detail = await getMyTemplate(templateId.value)
    fillForm(detail)
    if (isTeacher.value && detail.owner_role === 'teacher') {
      await loadPublications()
    }
  } catch (error) {
    errorMessage.value = errorText(error, '模板加载失败，请重试。')
  } finally {
    loading.value = false
  }
}

async function loadPublications(): Promise<void> {
  try {
    const page = await listPublications({ templateId: templateId.value, size: 50 })
    publications.value = page.items
  } catch (error) {
    errorMessage.value = errorText(error, '发布列表加载失败。')
  }
}

function onLevelChange(value: string | number | boolean | undefined): void {
  if (value === 'mock_exam') {
    level.value = 'mock_exam'
    recommendedMinutes.value = 20
    maxMinutes.value = 20
  } else {
    level.value = 'progressive'
    if (recommendedMinutes.value > maxMinutes.value) {
      recommendedMinutes.value = maxMinutes.value
    }
  }
}

function setWeight(key: string, value: number | null | undefined): void {
  weights.value = { ...weights.value, [key]: value ?? 0 }
}

async function onFileSelected(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) {
    return
  }
  uploading.value = true
  errorMessage.value = ''
  try {
    if (uploadedMaterial.value) {
      await deleteTrainingMaterial(uploadedMaterial.value.material_id, 'template')
      uploadedMaterial.value = null
    }
    uploadedMaterial.value = await uploadTemplateMaterial(file)
    removeMaterialFlag.value = false
  } catch (error) {
    errorMessage.value = errorText(error, '材料上传失败，请重试。')
  } finally {
    uploading.value = false
  }
}

async function removeMaterial(): Promise<void> {
  if (uploadedMaterial.value) {
    try {
      await deleteTrainingMaterial(uploadedMaterial.value.material_id, 'template')
    } catch (error) {
      errorMessage.value = errorText(error, '材料删除失败，请重试。')
      return
    }
    uploadedMaterial.value = null
  }
  if (existingMaterial.value) {
    existingMaterial.value = null
    removeMaterialFlag.value = true
  }
}

function validate(): string {
  if (!name.value.trim()) {
    return '模板名称必填，且不超过 100 字。'
  }
  if (name.value.trim().length > 100) {
    return '模板名称不能超过 100 字。'
  }
  if (isCopyMode.value) {
    return ''
  }
  if (!configLocked.value) {
    if (!topic.value.trim()) {
      return '课题不能为空，且不超过 100 字。'
    }
    if (recommendedMinutes.value < 1 || maxMinutes.value > 60
      || recommendedMinutes.value > maxMinutes.value) {
      return '时长需在 1—60 分钟之间，且推荐时长不能大于最高时长。'
    }
    if (weightTotal.value !== 100) {
      return '五项权重合计必须为 100。'
    }
    const invalidStudent = students.value.find((student) => !student.name.trim())
    if (invalidStudent) {
      return '虚拟学生姓名不能为空。'
    }
    if (students.value.length < 1 || students.value.length > 30) {
      return '虚拟学生人数需在 1—30 之间。'
    }
  }
  return ''
}

async function save(): Promise<void> {
  const invalid = validate()
  if (invalid) {
    errorMessage.value = invalid
    return
  }
  saving.value = true
  errorMessage.value = ''
  try {
    if (isCopyMode.value) {
      const copied = await copyTemplateFromPublication(
        copyFromPublicationId.value,
        name.value.trim(),
      )
      ElMessage.success('模板已复制，可继续调整配置')
      await router.replace({
        name: 'student-training-template-edit',
        params: { templateId: copied.template_id },
      })
      await load()
      return
    }
    if (isNew.value) {
      const created = await createMyTemplate({
        owner_role: isTeacher.value ? 'teacher' : 'student',
        name: name.value.trim(),
        training_level: level.value,
        topic: topic.value.trim(),
        textbook_version: textbookVersion.value.trim(),
        duration: {
          recommended_seconds: recommendedMinutes.value * 60,
          max_seconds: maxMinutes.value * 60,
        },
        weights: { ...weights.value },
        virtual_students: students.value.map(toWireStudent),
        material_id: uploadedMaterial.value?.material_id ?? null,
      })
      ElMessage.success('模板已创建')
      await router.replace({
        name: isTeacher.value
          ? 'teacher-training-template-detail'
          : 'student-training-template-edit',
        params: { templateId: created.template_id },
      })
      await load()
      return
    }

    const updated = await updateMyTemplate(templateId.value, configLocked.value
      ? { name: name.value.trim() }
      : {
          name: name.value.trim(),
          training_level: level.value,
          topic: topic.value.trim(),
          textbook_version: textbookVersion.value.trim(),
          duration: {
            recommended_seconds: recommendedMinutes.value * 60,
            max_seconds: maxMinutes.value * 60,
          },
          weights: { ...weights.value },
          virtual_students: students.value.map(toWireStudent),
          material_id: uploadedMaterial.value?.material_id ?? null,
          remove_material: removeMaterialFlag.value,
        })
    fillForm(updated)
    if (isTeacher.value) {
      await loadPublications()
    }
    ElMessage.success('模板已保存')
  } catch (error) {
    errorMessage.value = errorText(error, '保存失败，请重试。')
  } finally {
    saving.value = false
  }
}

function removeTemplate(): void {
  if (isNew.value) {
    return
  }
  deleteOpen.value = true
}

async function confirmRemove(): Promise<void> {
  try {
    await deleteMyTemplate(templateId.value)
    ElMessage.success('模板已删除')
    deleteOpen.value = false
    await router.push(backTarget.value)
  } catch (error) {
    errorMessage.value = errorText(error, '删除失败，请重试。')
  }
}

async function openPublish(): Promise<void> {
  publishError.value = ''
  selectedCourseIds.value = []
  publishVisible.value = true
  if (courses.value.length === 0) {
    try {
      const page = await listCourses({ scope: 'mine', status: 'active', page: 1, size: 100 })
      courses.value = page.items
    } catch (error) {
      publishError.value = errorText(error, '课程列表加载失败。')
    }
  }
}

async function publish(): Promise<void> {
  if (selectedCourseIds.value.length === 0) {
    publishError.value = '请选择至少一个目标课程。'
    return
  }
  publishing.value = true
  publishError.value = ''
  const failed: string[] = []
  for (const courseId of selectedCourseIds.value) {
    try {
      await publishTemplate(templateId.value, courseId)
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

async function unpublish(publication: TrainingPublicationView): Promise<void> {
  if (!window.confirm(`下架后「${publication.course_name}」的学生不再看到该模板；已选中训练记录保留至到期。确认下架？`)) {
    return
  }
  try {
    await unpublishPublication(publication.publication_id)
    ElMessage.success('发布已下架')
    await load()
  } catch (error) {
    errorMessage.value = errorText(error, '下架失败，请重试。')
  }
}

function back(): void {
  void router.push(backTarget.value)
}

onMounted(load)
</script>

<template>
  <div class="page page--form">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TEMPLATE / {{ isTeacher ? '教师模板' : '我的模板' }}</p>
        <h1 class="page-title">
          {{ isCopyMode ? '复制训练模板' : isNew ? '新建训练模板' : (name || '训练模板') }}
        </h1>
        <p class="page-lead">
          {{ isTeacher
            ? '创建后发布到课程；已发布模板配置只读，先下架再编辑。'
            : '学生可以创建自己的训练模板，也可以从教师模板复制后调整；训练时引用模板带入配置，仍可自由修改。' }}
        </p>
      </div>
      <div class="head-actions">
        <span v-if="template" class="badge badge--outline">{{ sourceLabel(template.source_type) }}</span>
        <button type="button" class="btn btn--ghost" @click="back">
          <AppIcon name="arrow-left" />{{ isTeacher ? '我的模板' : '返回训练' }}
        </button>
        <button
          v-if="!isNew"
          type="button"
          class="btn btn--danger"
          :disabled="saving"
          @click="removeTemplate"
        >
          <AppIcon name="trash" />删除模板
        </button>
        <button type="button" class="btn btn--secondary" :disabled="saving || loading" @click="save">
          <AppIcon name="check" />{{ isCopyMode ? '复制模板' : isNew ? '创建模板' : '保存模板' }}
        </button>
        <router-link
          v-if="!isTeacher && !isNew"
          :to="{ name: 'student-training-config', query: { mode: 'free', templateId: templateId } }"
          class="btn btn--primary"
        >
          <AppIcon name="play" />保存并去配置
        </router-link>
      </div>
    </header>

    <ErrorState v-if="errorMessage" title="模板操作失败" :message="errorMessage" @retry="save" />
    <div v-if="configLocked" class="alert alert--warning template-locked">
      <AppIcon name="alert-triangle" />
      <div><span>配置已锁定：该模板正在课程中发布，先下架全部发布后才能修改名称以外的配置。</span></div>
    </div>
    <LoadingState v-if="loading" text="正在加载训练模板…" />

    <div v-else-if="isCopyMode" class="template-editor-layout">
      <div class="template-form">
        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">01</span>
            <div><h2>复制教师模板</h2><p>复制会带上课题、档位、时长、权重、虚拟学生与参考材料；保存后可继续调整全部配置。</p></div>
          </div>
          <div class="editor-section__body">
            <div class="alert alert--info">
              <AppIcon name="info" />
              <div><span>保存后会出现在「我的模板」，不会影响原教师模板。</span></div>
            </div>
            <label class="field">
              <span class="label">模板名称 <span class="req">*</span></span>
              <input v-model="name" class="input" maxlength="100" placeholder="例如：荷塘月色（我的副本）">
            </label>
            <div v-if="copySource" class="copy-source">
              <p><strong>来源：</strong>{{ copySource.course_name }} · {{ copySource.name }}</p>
              <p>{{ levelLabel(copySource.training_level) }} · {{ formatDuration(copySource.recommended_duration_ms) }}（最高 {{ formatDuration(copySource.max_duration_ms) }}） · {{ copySource.virtual_students.length }} 名学生</p>
              <p>课题：{{ copySource.topic }}</p>
            </div>
          </div>
        </section>
      </div>

      <aside>
        <section class="summary-card">
          <div class="summary-card__head">
            <p class="eyebrow eyebrow--plain">TEMPLATE SUMMARY</p>
            <h2>模板摘要</h2>
            <p>{{ copySource ? `${levelLabel(copySource.training_level)} · ${formatDuration(copySource.recommended_duration_ms)}` : '复制教师模板' }}</p>
          </div>
          <dl class="summary-list">
            <div class="summary-row"><dt>模板名称</dt><dd>{{ name || '未命名模板' }}</dd></div>
            <div class="summary-row"><dt>来源</dt><dd>教师模板</dd></div>
            <div class="summary-row"><dt>课题</dt><dd>{{ copySource?.topic ?? '—' }}</dd></div>
            <div class="summary-row"><dt>档位</dt><dd>{{ copySource ? levelLabel(copySource.training_level) : '—' }}</dd></div>
            <div class="summary-row"><dt>虚拟学生</dt><dd>{{ copySource?.virtual_students.length ?? 0 }} 名</dd></div>
            <div class="summary-row"><dt>额度</dt><dd>复制后计入我的模板</dd></div>
          </dl>
          <div class="summary-card__foot">
            <button type="button" class="btn btn--primary btn--block" :disabled="saving" @click="save">
              <AppIcon name="check" />{{ saving ? '复制中…' : '复制到我的模板' }}
            </button>
            <p>保存后可在「我的模板」继续编辑与引用。</p>
          </div>
        </section>
      </aside>
    </div>

    <div v-else class="template-editor-layout">
      <div class="template-form">
        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">01</span>
            <div><h2>基本信息</h2><p>模板名称、课题、档位与时长；保存后可在「我的模板」继续编辑。</p></div>
          </div>
          <div class="editor-section__body">
            <div class="alert alert--info">
              <AppIcon name="info" />
              <div><span>{{ template ? `来源：${sourceLabel(template.source_type)} · 保存后可在「我的模板」继续编辑与引用。` : '自己创建 · 保存后出现在「我的模板」，训练时可引用并自由修改。' }}</span></div>
            </div>
            <div class="level-row">
              <div class="segmented" role="tablist" aria-label="训练档位">
                <button type="button" role="tab" :aria-selected="level === 'progressive'" :disabled="configLocked" @click="onLevelChange('progressive')">进阶</button>
                <button type="button" role="tab" :aria-selected="level === 'mock_exam'" :disabled="configLocked" @click="onLevelChange('mock_exam')">模拟考核</button>
              </div>
              <span class="level-note">进阶：15—20 分钟有提示；模拟考核：固定 20 分钟，到点自动结束。</span>
            </div>
            <div class="form-grid">
              <label class="field span-2">
                <span class="label">模板名称 <span class="req">*</span></span>
                <input v-model="name" class="input" maxlength="100" placeholder="例如：荷塘月色 · 进阶" :disabled="saving">
              </label>
              <label class="field">
                <span class="label">课题 <span class="req">*</span></span>
                <input v-model="topic" class="input" maxlength="100" :disabled="configLocked">
              </label>
              <label class="field">
                <span class="label">教材版本</span>
                <input v-model="textbookVersion" class="input" maxlength="100" :disabled="configLocked" placeholder="例如：部编版 · 八年级上册">
              </label>
              <label class="field">
                <span class="label">建议时长（分钟）</span>
                <input v-model.number="recommendedMinutes" class="input" type="number" min="1" max="60" :disabled="configLocked || level === 'mock_exam'">
              </label>
              <label class="field">
                <span class="label">最长时长（分钟）</span>
                <input v-model.number="maxMinutes" class="input" type="number" min="1" max="60" :disabled="configLocked || level === 'mock_exam'">
              </label>
            </div>
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">02</span>
            <div><h2>评分权重</h2><p>合计必须为 100；只影响最终分计算。</p></div>
          </div>
          <div class="editor-section__body">
            <div class="weight-stack" aria-hidden="true">
              <span v-for="key in DIMENSION_KEYS" :key="`bar-${key}`" :style="{ width: `${weights[key] ?? 0}%` }"></span>
            </div>
            <div v-for="key in DIMENSION_KEYS" :key="key" class="weight-row">
              <label :for="`tw-${key}`">{{ dimensionLabel(key) }}</label>
              <input
                :id="`tw-${key}`"
                :value="weights[key]"
                type="range"
                min="0"
                max="100"
                step="5"
                :disabled="configLocked"
                :aria-label="`${dimensionLabel(key)}权重`"
                @input="setWeight(key, Number(($event.target as HTMLInputElement).value))"
              >
              <output>{{ weights[key] ?? 0 }}</output>
            </div>
            <div class="weight-total" :class="weightTotal === 100 ? 'is-good' : 'is-bad'">
              <span>权重合计</span>
              <strong>{{ weightTotal }} / 100</strong>
            </div>
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">03</span>
            <div><h2>虚拟学生</h2><p>训练时仍可继续调整；模板只保存默认参数。</p></div>
          </div>
          <div class="editor-section__body">
            <VirtualStudentEditor v-model="students" :disabled="configLocked" />
          </div>
        </section>

        <section class="editor-section">
          <div class="editor-section__head">
            <span class="editor-section__num">04</span>
            <div><h2>参考材料</h2><p>可选；仅用于本次训练的评测上下文，不对其他学生展示。</p></div>
          </div>
          <div class="editor-section__body">
            <div v-if="currentMaterialName" class="material-row">
              <AppIcon name="file" />
              <div class="material-row__main">
                <strong>{{ currentMaterialName }}</strong>
                <span v-if="uploadedMaterial">{{ uploadedMaterial.char_count }} 字 · 待保存</span>
                <span v-else-if="existingMaterial">{{ existingMaterial.char_count }} 字 · {{ existingMaterial.mime }}</span>
              </div>
              <button type="button" class="btn btn--ghost btn--xs" :disabled="configLocked" @click="removeMaterial">移除</button>
            </div>
            <div v-else class="upload-zone">
              <AppIcon name="upload" />
              <strong>上传参考材料</strong>
              <span>支持 PDF / DOCX / TXT / MD，≤ 20 MB；上传后由后端解析文本</span>
              <label class="upload-zone__input">
                <input type="file" accept=".pdf,.docx,.txt,.md" :disabled="uploading || configLocked" @change="onFileSelected">
                <span>{{ uploading ? '解析中…' : '选择文件' }}</span>
              </label>
            </div>
          </div>
        </section>

        <section v-if="isTeacher && !isNew && ownerRole === 'teacher'" class="editor-section">
          <div class="editor-section__head">
            <div class="editor-section__num">05</div>
            <div><h2>发布到课程</h2><p>目标课程归档、你被移出课程或模板被删除时，发布会自动下架。</p></div>
          </div>
          <div class="editor-section__body">
            <div class="row publish-head">
              <span class="field-hint">发布时使用模板当前配置快照；之后模板修改不影响已发布内容。</span>
              <button type="button" class="btn btn--primary btn--sm" @click="openPublish">
                <AppIcon name="upload" />发布模板
              </button>
            </div>
            <p v-if="publications.length === 0" class="field-hint">尚未发布到任何课程。</p>
            <div v-else class="publication-list">
              <div v-for="publication in publications" :key="publication.publication_id" class="publication-row">
                <div class="publication-row__main">
                  <strong>{{ publication.course_name }}</strong>
                  <span>{{ levelLabel(publication.training_level) }} · {{ formatSeconds(publication.max_duration_seconds) }} · {{ publication.virtual_student_count }} 名学生 · 发布于 {{ formatDateTime(publication.published_at) }}</span>
                  <span v-if="publication.status === 'unpublished'" class="faint">
                    {{ unpublishReasonLabel(publication.unpublish_reason) }} · {{ formatDateTime(publication.unpublished_at) }}
                  </span>
                </div>
                <div class="publication-row__actions">
                  <span class="badge" :class="publication.status === 'published' ? 'badge--success' : 'badge--outline'">
                    {{ publication.status === 'published' ? '已发布' : '已下架' }}
                  </span>
                  <button
                    v-if="publication.status === 'published'"
                    type="button"
                    class="btn btn--ghost btn--xs action-danger"
                    @click="unpublish(publication)"
                  >
                    下架
                  </button>
                </div>
              </div>
            </div>
          </div>
        </section>

        <section v-if="isTeacher && !isNew && ownerRole === 'teacher'" class="editor-section">
          <div class="editor-section__head">
            <div class="editor-section__num">06</div>
            <div><h2>关联任务</h2><p>任务创建后使用发布时快照；模板后续修改 / 删除不影响任务。</p></div>
          </div>
          <div class="editor-section__body">
            <p v-if="linkedTasks.length === 0" class="field-hint">该模板尚未用于创建任务；在任务编辑页选择「从训练模板预填」后会在这里显示来源任务。</p>
            <div v-else class="linked-task-list">
              <div v-for="task in linkedTasks" :key="task.task_id" class="linked-task-row">
                <div>
                  <router-link v-if="task.status !== 'deleted'" :to="`/teacher/courses/${task.course_id}/tasks/${task.task_id}`" class="linked-task-list__title">{{ task.topic }}</router-link>
                  <span v-else class="linked-task-list__title">{{ task.topic }}</span>
                  <span class="field-hint">{{ task.course_name }} · 创建于 {{ formatDateTime(task.created_at) }}<template v-if="task.published_at"> · 发布于 {{ formatDateTime(task.published_at) }}</template></span>
                </div>
                <span class="badge" :class="task.status === 'published' ? 'badge--success' : task.status === 'deleted' ? 'badge--outline' : 'badge--warning'">
                  {{ { published: '已发布', closed: '已关闭', deleted: '已删除' }[task.status] }}
                </span>
              </div>
            </div>
          </div>
        </section>
      </div>

      <aside>
        <section class="summary-card">
          <div class="summary-card__head">
            <p class="eyebrow eyebrow--plain">TEMPLATE SUMMARY</p>
            <h2>模板摘要</h2>
            <p>{{ levelLabel(level) }} · {{ level === 'mock_exam' ? '固定 20 分钟' : '15—20 分钟' }}</p>
          </div>
          <dl class="summary-list">
            <div class="summary-row"><dt>模板名称</dt><dd>{{ name || '未命名模板' }}</dd></div>
            <div class="summary-row"><dt>来源</dt><dd>{{ template ? sourceLabel(template.source_type) : '自己创建' }}</dd></div>
            <div class="summary-row"><dt>课题</dt><dd>{{ topic || '未填写' }}</dd></div>
            <div class="summary-row"><dt>档位</dt><dd>{{ levelLabel(level) }}</dd></div>
            <div class="summary-row"><dt>时长</dt><dd>建议 {{ recommendedMinutes }} / 最长 {{ maxMinutes }} 分钟</dd></div>
            <div class="summary-row"><dt>权重</dt><dd>{{ weightTotal }} / 100</dd></div>
            <div class="summary-row"><dt>虚拟学生</dt><dd>{{ students.length }} 名</dd></div>
            <div class="summary-row"><dt>参考材料</dt><dd>{{ currentMaterialName || '未上传' }}</dd></div>
            <div v-if="template" class="summary-row"><dt>状态</dt><dd>{{ template.config_locked ? '配置已锁定' : '可编辑' }}</dd></div>
          </dl>
          <div class="checklist">
            <div class="check-item"><AppIcon name="check-circle" /><span>名称与课题完整</span></div>
            <div class="check-item" :class="{ 'check-item--warn': weightTotal !== 100 }">
              <AppIcon :name="weightTotal === 100 ? 'check-circle' : 'alert-triangle'" />
              <span>权重合计 {{ weightTotal }} / 100</span>
            </div>
            <div class="check-item"><AppIcon name="check-circle" /><span>虚拟学生 {{ students.length }} / 30</span></div>
            <div class="check-item check-item--warn"><AppIcon name="alert-triangle" /><span>引用训练时可自由修改</span></div>
          </div>
          <div class="summary-card__foot">
            <button type="button" class="btn btn--primary btn--block" :disabled="saving || loading" @click="save">
              <AppIcon name="check" />{{ saving ? '保存中…' : isNew ? '创建模板' : '保存模板' }}
            </button>
            <router-link
              v-if="!isTeacher && !isNew"
              :to="{ name: 'student-training-config', query: { mode: 'free', templateId: templateId } }"
              class="btn btn--secondary btn--block"
            >
              <AppIcon name="play" />保存并去配置
            </router-link>
            <p>保存后可在「我的模板」看到；训练配置引用时会带入当前配置。</p>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      v-model="publishVisible"
      title="发布到课程"
      subtitle="选择目标课程；已发布的课程不会重复出现"
    >
      <div v-if="publishError" class="alert alert--danger">
        <AppIcon name="alert-triangle" /><div>{{ publishError }}</div>
      </div>
      <p v-if="publishableCourses.length === 0" class="field-hint">
        没有可发布的目标课程；已发布的课程不会重复出现。
      </p>
      <div v-else class="publish-course-list">
        <label v-for="course in publishableCourses" :key="course.id" class="check-row publish-course-row">
          <input v-model="selectedCourseIds" type="checkbox" :value="course.id" hidden>
          <span class="check-box"><AppIcon name="check" /></span>
          <span>{{ course.name }} · {{ course.student_count }} 名学生</span>
        </label>
      </div>
      <p class="field-hint publish-note">
        发布时使用模板当前配置快照；之后模板修改不影响已发布内容，配置锁定期间需先下架再编辑。
      </p>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="publishVisible = false">取消</button>
        <button
          type="button"
          class="btn btn--primary"
          :disabled="publishing || publishableCourses.length === 0"
          @click="publish"
        >
          {{ publishing ? '发布中…' : '发布' }}
        </button>
      </template>
    </AppModal>

    <AppModal
      v-model="deleteOpen"
      title="删除我的模板"
      subtitle="仅删除自己的模板；教师发布的原模板不受影响。"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>
          删除「<strong>{{ name || '该模板' }}</strong>」后，模板会从「我的模板」移除；训练配置中不再出现。该模板关联的训练记录、录像 / 报告与参考材料会一并清理。此操作不可撤销。
        </div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteOpen = false">取消</button>
        <button type="button" class="btn btn--danger-solid" @click="confirmRemove">删除模板</button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/teacher-template-editor.css"></style>

<style scoped>
.template-locked {
  margin: 12px 0;
}

.upload-zone {
  position: relative;
}

.upload-zone__input {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.upload-zone__input input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}

.upload-zone__input span {
  color: var(--brand);
  font-size: 10px;
  font-weight: 600;
}

.copy-source {
  margin-top: 14px;
  padding: 12px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--r-sm);
  color: var(--text-3);
  font-size: 10px;
  line-height: 1.65;
}

.publish-head {
  justify-content: space-between;
  margin-bottom: 12px;
}

.publication-list,
.linked-task-list {
  display: grid;
  gap: 0;
}

.publication-row,
.linked-task-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 0;
  border-bottom: 1px solid var(--line);
}

.publication-row:last-child,
.linked-task-row:last-child {
  border-bottom: 0;
}

.publication-row__main,
.linked-task-row > div {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.publication-row__main strong,
.linked-task-list__title {
  color: var(--text);
  font-size: 11px;
  font-weight: 600;
}

.publication-row__main span {
  color: var(--text-3);
  font-size: 9px;
}

.publication-row__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
}

.action-danger {
  color: var(--danger);
}

.publish-course-list {
  display: grid;
  gap: 4px;
}

.publish-course-row {
  padding: 8px 10px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: var(--surface);
}

.publish-note {
  margin-top: 12px;
}
</style>
