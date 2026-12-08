<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  createTrainingSession,
  deleteTrainingMaterial,
  getMyTemplate,
  listMyTemplates,
  uploadTrainingMaterial,
} from './api'
import { formatSeconds, levelLabel, sourceLabel } from './format'
import { defaultStudents, fromWireStudents, toWireStudent } from './students'
import VirtualStudentEditor from './components/VirtualStudentEditor.vue'
import type {
  EditableStudent,
  TrainingLevel,
  TrainingMaterialView,
  TrainingTemplateDetail,
  TrainingTemplateSourceType,
  TrainingTemplateSummary,
} from './types'

/**
 * Training config (08 §12.4 / §12.5), laid out from `training-config.html`.
 *
 * `?mode=template&templateId=` starts a session from one of my templates;
 * `?mode=free[&templateId=]` is free training, optionally pre-filled from a
 * template. Template training keeps the template config; free training lets
 * every field be adjusted without touching the source template.
 */

type ConfigMode = 'template' | 'free'

const route = useRoute()
const router = useRouter()

const mode = ref<ConfigMode>(route.query.mode === 'free' ? 'free' : 'template')
const templateId = ref(String(route.query.templateId ?? ''))
const template = ref<TrainingTemplateDetail | null>(null)
const myTemplates = ref<TrainingTemplateSummary[]>([])

const level = ref<TrainingLevel>('progressive')
const topic = ref('')
const material = ref<TrainingMaterialView | null>(null)
const students = ref<EditableStudent[]>(defaultStudents())
const referenceName = ref('')

const loading = ref(true)
const starting = ref(false)
const uploading = ref(false)
const errorMessage = ref('')

const selectorVisible = ref(false)
const selectorKeyword = ref('')
const selectorSource = ref<TrainingTemplateSourceType | ''>('')
const selectorPage = ref(1)
const selectorSize = 6

const isTemplateMode = computed(() => mode.value === 'template')
const filteredTemplates = computed(() => {
  const keyword = selectorKeyword.value.trim().toLowerCase()
  return myTemplates.value.filter((item) => {
    if (selectorSource.value && item.source_type !== selectorSource.value) {
      return false
    }
    if (!keyword) {
      return true
    }
    return (
      item.name.toLowerCase().includes(keyword) || item.topic.toLowerCase().includes(keyword)
    )
  })
})
const pagedTemplates = computed(() => {
  const start = (selectorPage.value - 1) * selectorSize
  return filteredTemplates.value.slice(start, start + selectorSize)
})

const durationHint = computed(() =>
  level.value === 'mock_exam'
    ? '模拟考核固定 20 分钟，到点自动结束'
    : '进阶：推荐 15 分钟，最长 20 分钟',
)

const canStart = computed(() => {
  if (loading.value || starting.value || uploading.value) {
    return false
  }
  if (isTemplateMode.value) {
    return template.value !== null
  }
  return true
})

const templateMeta = computed(() => {
  if (!template.value) {
    return ''
  }
  return `${sourceLabel(template.value.source_type)} · ${levelLabel(template.value.training_level)} · ${formatSeconds(template.value.duration.recommended_seconds)} · ${template.value.virtual_students.length} 名虚拟学生`
})

const templateMark = computed(() => template.value?.name.slice(0, 1) ?? '模')

const startDuration = computed(() => {
  if (isTemplateMode.value) {
    return template.value ? formatSeconds(template.value.duration.recommended_seconds) : '—'
  }
  return level.value === 'mock_exam' ? '20 分钟' : '15—20 分钟'
})

const startSource = computed(() => {
  if (isTemplateMode.value) {
    return template.value ? `我的模板 · ${template.value.name}` : '未选择模板'
  }
  return referenceName.value ? `我的模板 · ${referenceName.value}` : '自由配置'
})

const startModeLabel = computed(() => {
  if (isTemplateMode.value) {
    return template.value
      ? `模板训练 · ${levelLabel(template.value.training_level)} · ${template.value.name}`
      : '模板训练'
  }
  return `自由训练 · ${levelLabel(level.value)} · ${topic.value.trim() || '未命名课题'}`
})

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

function syncQuery(): void {
  void router.replace({
    name: 'student-training-config',
    query: {
      mode: mode.value,
      ...(templateId.value ? { templateId: templateId.value } : {}),
      ...(mode.value === 'free' && route.query.level
        ? { level: String(route.query.level) }
        : {}),
    },
  })
}

async function loadMyTemplates(): Promise<void> {
  try {
    const page = await listMyTemplates({ role: 'student', status: 'active', size: 50 })
    myTemplates.value = page.items
  } catch (error) {
    errorMessage.value = errorText(error, '我的模板加载失败。')
  }
}

async function loadTemplate(id: string, prefill: boolean): Promise<void> {
  template.value = await getMyTemplate(id)
  if (isTemplateMode.value || prefill) {
    students.value = fromWireStudents(template.value.virtual_students)
  }
  if (!isTemplateMode.value && prefill) {
    level.value = template.value.training_level
    topic.value = template.value.topic
    referenceName.value = template.value.name
  }
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    await loadMyTemplates()
    if (templateId.value) {
      await loadTemplate(templateId.value, !isTemplateMode.value)
    } else if (isTemplateMode.value && myTemplates.value.length === 1) {
      const only = myTemplates.value[0]
      if (only) {
        templateId.value = only.template_id
        await loadTemplate(only.template_id, false)
        syncQuery()
      }
    } else if (!isTemplateMode.value) {
      const queryLevel = String(route.query.level ?? '')
      level.value = queryLevel === 'mock_exam' ? 'mock_exam' : 'progressive'
    }
  } catch (error) {
    errorMessage.value = errorText(error, '训练配置加载失败，请重试。')
  } finally {
    loading.value = false
  }
}

function switchMode(next: ConfigMode): void {
  if (mode.value === next) {
    return
  }
  mode.value = next
  errorMessage.value = ''
  if (next === 'template') {
    if (!templateId.value) {
      selectorVisible.value = true
    } else {
      void loadTemplate(templateId.value, false)
    }
  } else {
    if (template.value) {
      level.value = template.value.training_level
      topic.value = template.value.topic
      students.value = fromWireStudents(template.value.virtual_students)
      referenceName.value = template.value.name
    } else {
      resetFreeConfig()
    }
  }
  syncQuery()
}

function resetFreeConfig(): void {
  templateId.value = ''
  template.value = null
  referenceName.value = ''
  level.value = 'progressive'
  topic.value = ''
  students.value = defaultStudents()
}

function clearReference(): void {
  resetFreeConfig()
  syncQuery()
}

function openSelector(): void {
  selectorKeyword.value = ''
  selectorPage.value = 1
  selectorVisible.value = true
}

function chooseTemplate(item: TrainingTemplateSummary): void {
  selectorVisible.value = false
  templateId.value = item.template_id
  errorMessage.value = ''
  void loadTemplate(item.template_id, !isTemplateMode.value).then(syncQuery)
}

function setSelectorSource(value: TrainingTemplateSourceType | ''): void {
  selectorSource.value = value
  selectorPage.value = 1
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
    material.value = await uploadTrainingMaterial(file)
  } catch (error) {
    errorMessage.value = errorText(error, '材料上传失败，请重试。')
  } finally {
    uploading.value = false
  }
}

async function removeMaterial(): Promise<void> {
  if (!material.value) {
    return
  }
  try {
    await deleteTrainingMaterial(material.value.material_id, 'free_session')
    material.value = null
  } catch (error) {
    errorMessage.value = errorText(error, '材料删除失败，请重试。')
  }
}

async function start(): Promise<void> {
  if (isTemplateMode.value && !template.value) {
    errorMessage.value = '请先选择一个我的模板。'
    return
  }
  const invalid = students.value.find((student) => !student.name.trim())
  if (invalid) {
    errorMessage.value = '虚拟学生姓名不能为空。'
    return
  }
  starting.value = true
  errorMessage.value = ''
  try {
    const session = await createTrainingSession({
      template_id: isTemplateMode.value ? template.value?.template_id ?? null : null,
      publication_id: null,
      training_level: isTemplateMode.value
        ? template.value?.training_level ?? level.value
        : level.value,
      course_id: null,
      topic: isTemplateMode.value ? null : topic.value.trim() || null,
      virtual_students: students.value.map(toWireStudent),
      material_id: isTemplateMode.value ? null : material.value?.material_id ?? null,
    })
    await router.push(`/student/training/sessions/${session.session_id}/classroom`)
  } catch (error) {
    errorMessage.value = errorText(error, '训练创建失败，请重试。')
  } finally {
    starting.value = false
  }
}

function back(): void {
  void router.push('/student/training')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING CONFIG / 训练配置</p>
        <h1 class="page-title">训练配置</h1>
        <p class="page-lead">确认训练内容与虚拟学生后开始。进入课堂后会请求摄像头、麦克风和共享窗口权限，并开始录制。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="back">
          <AppIcon name="arrow-left" />返回训练
        </button>
      </div>
    </header>

    <ErrorState v-if="errorMessage" title="训练配置加载失败" :message="errorMessage" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载训练配置…" />

    <div v-else class="training-config-layout">
      <div class="training-config-main">
        <div class="mode-switch">
          <div class="segmented" role="tablist" aria-label="训练方式">
            <button
              type="button"
              role="tab"
              :aria-selected="isTemplateMode"
              @click="switchMode('template')"
            >
              使用模板
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="!isTemplateMode"
              @click="switchMode('free')"
            >
              自由训练
            </button>
          </div>
          <span>{{ isTemplateMode ? '模板训练：时长与权重由模板固定，只调整虚拟学生。' : '自由训练：可空白开始，也可引用我的模板带入配置，带入后所有字段可修改。' }}</span>
        </div>

        <section v-if="isTemplateMode" class="config-card">
          <div class="config-card__head">
            <div>
              <h2>模板信息</h2>
              <p>来自我的模板或教师发布；模板训练沿用配置，只调整虚拟学生。</p>
            </div>
            <div class="row" style="gap: 8px; align-items: center">
              <span v-if="template" class="badge badge--success">{{ levelLabel(template.training_level) }}</span>
              <button type="button" class="btn btn--secondary btn--sm" @click="openSelector">
                <AppIcon name="layers" />更换模板
              </button>
            </div>
          </div>
          <div class="config-card__body">
            <EmptyState v-if="!template" description="还没有可用的我的模板">
              <button type="button" class="btn btn--primary btn--sm" @click="openSelector">选择模板</button>
            </EmptyState>
            <template v-else>
              <div class="template-summary">
                <span class="template-summary__mark">{{ templateMark }}</span>
                <div class="template-summary__main">
                  <h3>{{ template.name }}</h3>
                  <p>{{ templateMeta }}</p>
                </div>
                <div class="template-summary__side">
                  <span class="chip chip--muted">三路录制</span>
                  <span class="chip chip--muted">可调整学生</span>
                </div>
              </div>
              <div class="config-meta">
                <div><span>训练档位</span><strong>{{ levelLabel(template.training_level) }}</strong></div>
                <div>
                  <span>建议 / 最长</span>
                  <strong>{{ formatSeconds(template.duration.recommended_seconds) }} / {{ formatSeconds(template.duration.max_seconds) }}</strong>
                </div>
                <div><span>虚拟学生</span><strong>{{ template.virtual_students.length }} 名</strong></div>
                <div><span>录制</span><strong>摄像头 / 屏幕 / 麦克风</strong></div>
              </div>
              <div class="config-note">
                <AppIcon name="info" />
                <span>模板训练不展示参考材料与评分权重；如需修改配置，请到「自由训练」引用此模板，带入后可自由调整。</span>
              </div>
            </template>
          </div>
        </section>

        <section v-else class="config-card">
          <div class="config-card__head">
            <div>
              <h2>自由训练设置</h2>
              <p>空白开始，或引用我的模板带入配置；带入后所有字段可自由修改。</p>
            </div>
            <button type="button" class="btn btn--secondary btn--sm" @click="openSelector">
              <AppIcon name="layers" />引用模板填写配置
            </button>
          </div>
          <div class="config-card__body">
            <div v-if="referenceName" class="free-template-bar">
              <AppIcon name="layers" />
              <div class="free-template-bar__main">
                <strong>已引用：{{ referenceName }}</strong>
                <span>已带入课题、档位与虚拟学生；以下配置均可自由修改，不会改动原模板。</span>
              </div>
              <button type="button" class="btn btn--ghost btn--xs" @click="clearReference">清除引用</button>
            </div>
            <div class="free-grid">
              <div class="free-level">
                <div class="segmented" role="tablist" aria-label="自由训练档位">
                  <button
                    type="button"
                    role="tab"
                    :aria-selected="level === 'progressive'"
                    @click="level = 'progressive'"
                  >
                    进阶
                  </button>
                  <button
                    type="button"
                    role="tab"
                    :aria-selected="level === 'mock_exam'"
                    @click="level = 'mock_exam'"
                  >
                    模拟考核
                  </button>
                </div>
                <span>{{ durationHint }}</span>
              </div>
              <div class="form-grid">
                <label class="field span-2">
                  <span class="label">课题（可选）</span>
                  <input v-model="topic" class="input" maxlength="100" placeholder="例如：荷塘月色">
                </label>
              </div>
              <div class="upload-zone">
                <AppIcon name="upload" />
                <strong>上传参考材料（可选）</strong>
                <span v-if="!material">支持 PDF / DOCX / TXT / MD，≤ 20 MB；仅用于评测</span>
                <template v-else>
                  <strong>{{ material.filename }}</strong>
                  <span>{{ material.char_count }} 字 · 仅用于评测，教师 / 管理员不可见</span>
                  <button type="button" class="btn btn--ghost btn--xs" @click="removeMaterial">移除</button>
                </template>
                <label v-if="!material" class="upload-zone__input">
                  <input
                    type="file"
                    accept=".pdf,.docx,.txt,.md"
                    :disabled="uploading"
                    @change="onFileSelected"
                  >
                  <span>{{ uploading ? '解析中…' : '选择文件' }}</span>
                </label>
              </div>
              <div class="free-actions">
                <span>想复用这次配置？保存为模板后，下次可在「我的模板」直接引用。</span>
                <router-link :to="{ name: 'student-training-template-new', query: { source: 'free' } }" class="btn btn--ghost btn--sm">
                  <AppIcon name="check" />存为我的模板
                </router-link>
              </div>
            </div>
          </div>
        </section>

        <section class="config-card">
          <div class="config-card__head">
            <div>
              <h2>虚拟学生</h2>
              <p>人数 1—30；本次训练可调整参数，不影响模板本身。</p>
            </div>
            <span class="badge">{{ students.length }} 名</span>
          </div>
          <div class="config-card__body">
            <VirtualStudentEditor v-model="students" />
          </div>
        </section>

        <section class="config-card">
          <div class="config-card__head">
            <div><h2>训练规则</h2><p>开始前请确认。</p></div>
          </div>
          <div class="config-card__body">
            <div class="rule-list">
              <div class="rule-item"><AppIcon name="camera" /><span>本次训练会录制摄像头、屏幕与麦克风；开始后不可暂停。</span></div>
              <div class="rule-item"><AppIcon name="clock" /><span>进阶建议 15—20 分钟；模拟考核固定 20 分钟，到点自动结束。</span></div>
              <div class="rule-item"><AppIcon name="shield" /><span>训练录像仅本人可见；教师 / 管理员不可查看。保留记录后可生成报告。</span></div>
              <div class="rule-item"><AppIcon name="refresh" /><span>刷新或关闭页面会丢失本次录制；请保持网络稳定。</span></div>
            </div>
          </div>
        </section>
      </div>

      <aside>
        <section class="start-card">
          <div class="start-card__head">
            <p class="eyebrow eyebrow--plain">READY TO START</p>
            <h2>开始训练</h2>
            <p>{{ startModeLabel }}</p>
          </div>
          <dl class="start-list">
            <div class="start-row"><dt>来源</dt><dd>{{ startSource }}</dd></div>
            <div class="start-row"><dt>档位</dt><dd>{{ isTemplateMode ? (template ? levelLabel(template.training_level) : '—') : levelLabel(level) }}</dd></div>
            <div class="start-row"><dt>时长</dt><dd>{{ startDuration }}</dd></div>
            <div class="start-row"><dt>虚拟学生</dt><dd>{{ students.length }} 名</dd></div>
            <div class="start-row"><dt>录制</dt><dd>三路录制</dd></div>
            <div class="start-row"><dt>保留</dt><dd>训练记录 1 个月</dd></div>
          </dl>
          <div class="start-checks">
            <div class="check-item"><AppIcon name="check-circle" /><span>摄像头 / 麦克风已就绪</span></div>
            <div class="check-item"><AppIcon name="check-circle" /><span>已了解录制与保留规则</span></div>
            <div class="check-item"><AppIcon name="check-circle" /><span>虚拟学生参数可调整</span></div>
          </div>
          <div class="start-card__foot">
            <button
              type="button"
              class="btn btn--primary btn--lg btn--block"
              :disabled="!canStart"
              :aria-busy="starting"
              @click="start"
            >
              <AppIcon name="play" />{{ starting ? '正在创建课堂…' : '开始训练' }}
            </button>
            <p>点击后会请求设备权限，并开始三路录制</p>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      v-model="selectorVisible"
      title="选择模板"
      subtitle="我的模板包含自己创建与从教师模板复制的全部模板"
      wide
    >
      <div class="template-picker__search">
        <label class="input-affix">
          <AppIcon name="search" />
          <input
            v-model="selectorKeyword"
            class="input"
            type="search"
            placeholder="搜索模板名称 / 课题 / 来源"
            aria-label="搜索我的模板"
            @input="selectorPage = 1"
          >
        </label>
        <div class="picker-scope" role="group" aria-label="模板来源筛选">
          <button type="button" class="chip" :class="{ 'is-active': selectorSource === '' }" @click="setSelectorSource('')">全部</button>
          <button type="button" class="chip" :class="{ 'is-active': selectorSource === 'template' }" @click="setSelectorSource('template')">复制的</button>
          <button type="button" class="chip" :class="{ 'is-active': selectorSource === 'manual' }" @click="setSelectorSource('manual')">创建的</button>
        </div>
      </div>
      <EmptyState v-if="pagedTemplates.length === 0" description="没有匹配的模板；请调整搜索词或来源筛选。" icon="layers" />
      <div v-else class="template-picker__list" role="listbox" aria-label="我的模板列表">
        <button
          v-for="item in pagedTemplates"
          :key="item.template_id"
          type="button"
          class="template-pick"
          role="option"
          :aria-selected="item.template_id === templateId"
          @click="chooseTemplate(item)"
        >
          <span class="radio-dot" aria-hidden="true"></span>
          <span class="template-pick__main">
            <strong>{{ item.name }}</strong>
            <span>{{ sourceLabel(item.source_type) }} · {{ item.topic }} · {{ levelLabel(item.training_level) }} · {{ formatSeconds(item.duration_seconds) }} · {{ item.virtual_student_count }} 名虚拟学生</span>
          </span>
          <span class="template-pick__side">
            <strong>{{ sourceLabel(item.source_type) }}</strong>
            <span>{{ item.updated_at ? new Date(item.updated_at).toLocaleDateString('zh-CN') : '—' }}</span>
          </span>
        </button>
      </div>
      <div class="template-picker__foot">
        <span class="pagination__info">共 {{ filteredTemplates.length }} 个我的模板 · 显示 {{ pagedTemplates.length }}</span>
        <AppPagination
          v-model:page="selectorPage"
          :page-size="selectorSize"
          :total="filteredTemplates.length"
          label="我的模板分页"
        />
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="selectorVisible = false">取消</button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/training-config.css"></style>

<style scoped>
.training-config-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 330px;
  gap: 24px;
  align-items: start;
}

.config-card {
  margin-bottom: 16px;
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

.template-pick {
  width: 100%;
  background: transparent;
  text-align: left;
}

@media (max-width: 1180px) {
  .training-config-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
