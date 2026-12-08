<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  deleteMyTemplate,
  listMyTemplates,
  listStudentTemplates,
  listTrainingRecords,
} from './api'
import { formatDuration, formatSeconds, levelLabel, sourceLabel } from './format'
import type {
  StudentTemplateCard,
  TrainingLevel,
  TrainingRecordView,
  TrainingTemplateSummary,
} from './types'

/** Student training entry (08 §12.2), laid out from `student-training.html`. */

const router = useRouter()
const level = ref<TrainingLevel>('progressive')
const publications = ref<StudentTemplateCard[]>([])
const myTemplates = ref<TrainingTemplateSummary[]>([])
const records = ref<TrainingRecordView[]>([])
const loading = ref(false)
const errorMessage = ref('')
const deleteTarget = ref<TrainingTemplateSummary | null>(null)
const deleting = ref(false)

const myTemplateQuota = 30

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

const recordsThisWeek = computed(() => {
  const now = new Date()
  const day = now.getDay() || 7
  const start = new Date(now)
  start.setHours(0, 0, 0, 0)
  start.setDate(now.getDate() - day + 1)
  return records.value.filter((record) => new Date(record.selected_at) >= start).length
})

const averageTrainingScore = computed(() => {
  const scores = records.value
    .map((record) => record.total_score)
    .filter((score): score is number => typeof score === 'number')
  if (scores.length === 0) {
    return null
  }
  return Math.round((scores.reduce((sum, score) => sum + score, 0) / scores.length) * 10) / 10
})

const recentRecords = computed(() => records.value.slice(0, 3))

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const [published, mine, recordPage] = await Promise.all([
      listStudentTemplates(level.value, null, 1, 50),
      listMyTemplates({ role: 'student', level: level.value, status: 'active', size: 50 }),
      listTrainingRecords(1, 50).catch(() => ({ items: [], total: 0, page: 1, size: 50 })),
    ])
    publications.value = published.items
    myTemplates.value = mine.items
    records.value = recordPage.items
  } catch (error) {
    errorMessage.value = errorText(error, '训练模板加载失败，请重试。')
  } finally {
    loading.value = false
  }
}

function startPublication(card: StudentTemplateCard): void {
  void router.push({
    name: 'student-training-template',
    params: { publicationId: card.publication_id },
  })
}

function copyPublication(card: StudentTemplateCard): void {
  void router.push({
    name: 'student-training-template-new',
    query: { source: 'copy', from: card.publication_id },
  })
}

function startMyTemplate(template: TrainingTemplateSummary): void {
  void router.push({
    name: 'student-training-config',
    query: { mode: 'template', templateId: template.template_id },
  })
}

function referenceMyTemplate(template: TrainingTemplateSummary): void {
  void router.push({
    name: 'student-training-config',
    query: { mode: 'free', templateId: template.template_id },
  })
}

function editMyTemplate(template: TrainingTemplateSummary): void {
  void router.push({
    name: 'student-training-template-edit',
    params: { templateId: template.template_id },
  })
}

function openDelete(template: TrainingTemplateSummary): void {
  deleteTarget.value = template
}

async function confirmDelete(): Promise<void> {
  const target = deleteTarget.value
  if (!target) {
    return
  }
  deleting.value = true
  try {
    await deleteMyTemplate(target.template_id)
    ElMessage.success('模板已删除')
    deleteTarget.value = null
    await load()
  } catch (error) {
    errorMessage.value = errorText(error, '删除失败，请重试。')
  } finally {
    deleting.value = false
  }
}

function createMyTemplate(): void {
  void router.push({ name: 'student-training-template-new' })
}

function startFree(): void {
  void router.push({ name: 'student-training-config', query: { mode: 'free' } })
}

function openRecords(): void {
  void router.push('/student/training/records')
}

function openRecord(record: TrainingRecordView): void {
  if (record.report_available) {
    void router.push(`/student/training/records/${record.record_id}/report`)
    return
  }
  void router.push(`/student/training/records/${record.record_id}`)
}

function shortDate(value: string): string {
  return new Date(value).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function recordScore(record: TrainingRecordView): string {
  return record.total_score == null ? '…' : record.total_score.toFixed(1)
}

watch(level, () => void load())
onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING / 训练</p>
        <h1 class="page-title">训练</h1>
        <p class="page-lead">选择教师发布的模板，或创建 / 复制自己的模板；训练配置可引用全部我的模板，再自由调整。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="openRecords">
          <AppIcon name="clock" />训练记录
        </button>
        <button type="button" class="btn btn--primary" @click="startFree">
          <AppIcon name="sparkles" />自由训练
        </button>
      </div>
    </header>

    <div class="stat-strip training-stat-strip">
      <div class="stat">
        <div class="stat__label">本周训练</div>
        <div class="stat__value">{{ recordsThisWeek }}</div>
        <div class="stat__meta">最近 1 个月训练记录</div>
      </div>
      <div class="stat">
        <div class="stat__label">教师模板</div>
        <div class="stat__value">{{ publications.length }}</div>
        <div class="stat__meta">当前档位可见</div>
      </div>
      <div class="stat">
        <div class="stat__label">我的模板</div>
        <div class="stat__value">{{ myTemplates.length }} <small>/ {{ myTemplateQuota }}</small></div>
        <div class="stat__meta">含复制与自建</div>
      </div>
      <div class="stat">
        <div class="stat__label">训练平均分</div>
        <div class="stat__value stat__value--brand">{{ averageTrainingScore ?? '—' }}</div>
        <div class="stat__meta">最近记录</div>
      </div>
    </div>

    <ErrorState
      v-if="errorMessage"
      title="训练模板加载失败"
      :message="errorMessage"
      @retry="load"
    />
    <LoadingState v-else-if="loading" text="正在加载训练模板…" />

    <div v-else class="training-layout">
      <div class="training-main">
        <div class="level-row">
          <div class="segmented" role="tablist" aria-label="训练档位">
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
          <span class="level-note">进阶：15—20 分钟，有提示；模拟考核：固定 20 分钟，到点自动结束。</span>
        </div>

        <section>
          <div class="section-head">
            <div>
              <h2>教师发布模板</h2>
              <p>来自当前课程的教师模板 · 不显示参考材料与权重</p>
            </div>
            <span class="count-badge"><AppIcon name="layers" />{{ publications.length }} 个</span>
          </div>

          <EmptyState
            v-if="publications.length === 0"
            description="当前档位暂无教师模板，可自由训练或从零创建个人模板"
            icon="layers"
          />
          <div v-else class="template-grid">
            <article
              v-for="(card, index) in publications"
              :key="card.publication_id"
              class="template-card"
              :class="{ 'template-card--recommended': index === 0 && !card.copied }"
            >
              <div class="template-card__top">
                <span class="template-card__icon">
                  <AppIcon :name="card.training_level === 'mock_exam' ? 'target' : 'book-open'" />
                </span>
                <span
                  class="badge"
                  :class="card.copied ? '' : index === 0 ? 'badge--accent' : 'badge--outline'"
                >
                  {{ card.copied ? '已复制' : index === 0 ? '推荐' : levelLabel(card.training_level) }}
                </span>
              </div>
              <h3>{{ card.name }}</h3>
              <p class="template-card__course">{{ card.course_name }} · {{ levelLabel(card.training_level) }}</p>
              <div class="template-card__meta">
                <span><AppIcon name="clock" />{{ formatDuration(card.duration_ms) }}</span>
                <span><AppIcon name="users" />{{ card.virtual_student_count }} 名学生</span>
                <span><AppIcon name="camera" />三路录制</span>
              </div>
              <div class="template-card__foot">
                <button type="button" class="btn btn--primary btn--sm" @click="startPublication(card)">
                  开始训练
                </button>
                <span class="spacer"></span>
                <button
                  type="button"
                  class="btn btn--ghost btn--sm"
                  :disabled="card.copied"
                  @click="copyPublication(card)"
                >
                  {{ card.copied ? '已复制' : '复制到我的模板' }}
                </button>
              </div>
            </article>
          </div>
          <div class="list-foot">
            <span class="list-foot__info">共 {{ publications.length }} 个教师模板 · 当前档位 {{ levelLabel(level) }}</span>
            <AppPagination :page="1" :page-size="Math.max(1, publications.length)" :total="publications.length" />
          </div>
        </section>

        <section>
          <div class="section-head">
            <div>
              <h2>我的模板</h2>
              <p>自己创建或从教师模板复制；训练配置可引用全部模板并自由修改</p>
            </div>
            <span class="count-badge"><AppIcon name="layers" />{{ myTemplates.length }} / {{ myTemplateQuota }}</span>
          </div>
          <div class="template-grid">
            <article
              v-for="template in myTemplates"
              :key="template.template_id"
              class="template-card template-card--mine"
            >
              <div class="template-card__top">
                <span class="template-card__icon">
                  <AppIcon :name="template.source_type === 'template' ? 'refresh' : 'edit'" />
                </span>
                <span class="badge badge--success">{{ template.status }}</span>
              </div>
              <h3>{{ template.name }}</h3>
              <p class="template-card__course">
                {{ sourceLabel(template.source_type) }} · {{ levelLabel(template.training_level) }} ·
                {{ formatSeconds(template.duration_seconds) }} · {{ template.virtual_student_count }} 名学生
              </p>
              <div class="template-card__meta">
                <span><AppIcon name="refresh" />更新于 {{ shortDate(template.updated_at) }}</span>
                <span><AppIcon name="layers" />{{ sourceLabel(template.source_type) }}</span>
              </div>
              <div class="template-card__foot">
                <button type="button" class="btn btn--primary btn--sm" @click="startMyTemplate(template)">
                  开始训练
                </button>
                <button type="button" class="btn btn--ghost btn--sm" @click="referenceMyTemplate(template)">
                  引用配置
                </button>
                <span class="spacer"></span>
                <button type="button" class="btn btn--ghost btn--sm" @click="editMyTemplate(template)">编辑</button>
                <button type="button" class="btn btn--ghost btn--sm action-danger" @click="openDelete(template)">
                  删除
                </button>
              </div>
            </article>

            <div class="create-card">
              <span class="create-card__icon"><AppIcon name="plus" /></span>
              <h3>从零创建模板</h3>
              <p>设置课题、档位、时长与虚拟学生；保存后可在训练配置中引用，并继续自由修改。</p>
              <button type="button" class="btn btn--secondary btn--sm" @click="createMyTemplate">新建模板</button>
            </div>
          </div>
          <div class="list-foot">
            <span class="list-foot__info">共 {{ myTemplates.length }} 个我的模板 · 当前档位 {{ levelLabel(level) }}</span>
            <AppPagination :page="1" :page-size="Math.max(1, myTemplates.length)" :total="myTemplates.length" />
          </div>
        </section>

        <section id="free">
          <div class="free-card">
            <span class="free-card__icon"><AppIcon name="sparkles" /></span>
            <div class="free-card__body">
              <h2>自由训练</h2>
              <p>空白开始，或引用我的模板带入课题、时长与虚拟学生；带入后所有配置都可以自由修改。</p>
            </div>
            <button type="button" class="btn btn--primary" @click="startFree">
              <AppIcon name="arrow-right" />开始自由训练
            </button>
          </div>
        </section>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">训练路径</h2>
              <p class="card-sub">进阶 → 模拟考核</p>
            </div>
          </div>
          <div class="card-body">
            <div class="path">
              <div class="path-step" :class="{ 'is-active': level === 'progressive' }">
                <span class="path-step__mark">1</span>
                <div><strong>进阶训练</strong><span>有提示、可调整虚拟学生；先练稳课堂结构。</span></div>
              </div>
              <div class="path-step" :class="{ 'is-active': level === 'mock_exam' }">
                <span class="path-step__mark">2</span>
                <div><strong>模拟考核</strong><span>固定 20 分钟，到点自动结束；用于检验真实水平。</span></div>
              </div>
            </div>
          </div>
        </section>

        <section class="side-card" id="records">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">最近记录</h2>
              <p class="card-sub">每条保留 1 个月</p>
            </div>
            <button type="button" class="chip" @click="openRecords">全部</button>
          </div>
          <div class="card-body side-records">
            <div v-if="recentRecords.length === 0" class="field-hint">暂无训练记录。</div>
            <div v-else class="record-list">
              <button
                v-for="record in recentRecords"
                :key="record.record_id"
                type="button"
                class="record"
                @click="openRecord(record)"
              >
                <span class="record__score" :class="{ 'record__score--muted': record.total_score == null }">
                  {{ recordScore(record) }}
                </span>
                <div class="record__main">
                  <strong>{{ record.topic }} · {{ levelLabel(record.training_level) }}</strong>
                  <span>{{ shortDate(record.selected_at) }} · {{ record.status === 'evaluated' ? '已完成' : '评测中' }} · 剩 {{ record.remaining_days }} 天</span>
                </div>
                <span v-if="record.report_available" class="btn btn--ghost btn--xs">报告</span>
                <span v-else class="badge badge--warning">等待</span>
              </button>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">模板额度</h2>
              <p class="card-sub">个人模板 · active</p>
            </div>
            <span class="badge">{{ myTemplates.length }} / {{ myTemplateQuota }}</span>
          </div>
          <div class="card-body">
            <div class="quota"><span>已使用</span><strong>{{ myTemplates.length }} / {{ myTemplateQuota }}</strong></div>
            <p class="field-hint quota-note">创建、复制共用同一额度；教师模板发布到课程后仍归教师所有。</p>
          </div>
        </section>
      </aside>
    </div>

    <AppModal
      :model-value="deleteTarget !== null"
      title="删除我的模板"
      subtitle="仅删除自己的模板；教师发布的原模板不受影响。"
      @update:model-value="deleteTarget = null"
    >
      <div class="alert alert--danger">
        <AppIcon name="alert-triangle" />
        <div>
          删除「<strong>{{ deleteTarget?.name }}</strong>」后，训练配置中将不再出现该模板；该模板关联的训练记录、录像 / 报告与参考材料会一并清理。此操作不可撤销。
        </div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="deleteTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="deleting" @click="confirmDelete">
          {{ deleting ? '删除中…' : '删除模板' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/student-training.css"></style>

<style scoped>
.training-stat-strip {
  margin-bottom: 22px;
}

.side-records {
  padding-top: 6px;
  padding-bottom: 6px;
}

.record {
  width: 100%;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.record:hover {
  background: var(--brand-wash);
}

.record__score--muted {
  color: var(--warning);
}

.quota-note {
  margin-top: 10px;
  line-height: 1.6;
}
</style>
