<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  copyTemplateFromPublication,
  createTrainingSession,
  getStudentTemplate,
} from './api'
import { dimensionLabel, formatDuration, levelLabel } from './format'
import { defaultStudents, fromWireStudents, toWireStudent } from './students'
import VirtualStudentEditor from './components/VirtualStudentEditor.vue'
import type { EditableStudent, StudentTemplateDetail } from './types'

/** Teacher-publication config (08 §12.4); only the public config is shown, students are editable. */

const route = useRoute()
const router = useRouter()
const publicationId = computed(() => String(route.params.publicationId ?? ''))

const detail = ref<StudentTemplateDetail | null>(null)
const students = ref<EditableStudent[]>(defaultStudents())
const loading = ref(true)
const starting = ref(false)
const copying = ref(false)
const errorMessage = ref('')

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    detail.value = await getStudentTemplate(publicationId.value)
    students.value = fromWireStudents(detail.value.virtual_students)
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '模板加载失败，请重试。'
  } finally {
    loading.value = false
  }
}

function back(): void {
  void router.push('/student/training')
}

async function start(): Promise<void> {
  if (!detail.value) {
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
      template_id: null,
      publication_id: detail.value.publication_id,
      training_level: detail.value.training_level,
      course_id: null,
      topic: null,
      virtual_students: students.value.map(toWireStudent),
      material_id: null,
    })
    await router.push(`/student/training/sessions/${session.session_id}/classroom`)
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '训练创建失败，请重试。'
  } finally {
    starting.value = false
  }
}

async function copyToMine(): Promise<void> {
  if (!detail.value || detail.value.copied) {
    return
  }
  copying.value = true
  errorMessage.value = ''
  try {
    await copyTemplateFromPublication(detail.value.publication_id, null)
    detail.value = { ...detail.value, copied: true }
    ElMessage.success('已复制到我的模板')
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? error.message
      : '复制模板失败，请重试。'
  } finally {
    copying.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TRAINING TEMPLATE / 教师模板</p>
        <h1 class="page-title">{{ detail?.name ?? '训练配置' }}</h1>
        <p class="page-lead">
          {{ detail ? `${detail.topic} · ${detail.course_name}` : '确认训练内容与虚拟学生后开始。' }}
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="back">
          <AppIcon name="arrow-left" />返回训练
        </button>
        <button
          v-if="detail && !detail.copied"
          type="button"
          class="btn btn--secondary"
          :disabled="copying"
          @click="copyToMine"
        >
          <AppIcon name="layers" />{{ copying ? '复制中…' : '复制到我的模板' }}
        </button>
      </div>
    </header>

    <ErrorState v-if="errorMessage" title="模板加载失败" :message="errorMessage" @retry="load" />
    <LoadingState v-else-if="loading" text="正在加载模板配置…" />
    <EmptyState v-else-if="!detail" description="未找到教师模板" icon="layers" />

    <div v-else class="training-config-layout">
      <div class="training-config-main">
        <section class="config-card">
          <div class="config-card__head">
            <div>
              <h2>模板信息</h2>
              <p>来自教师发布的模板；模板训练沿用配置，只调整虚拟学生。</p>
            </div>
            <div class="row" style="gap: 8px; align-items: center">
              <span v-if="detail.copied" class="badge badge--success">已复制</span>
              <span class="badge badge--success">{{ levelLabel(detail.training_level) }}</span>
            </div>
          </div>
          <div class="config-card__body">
            <div class="template-summary">
              <span class="template-summary__mark">{{ detail.name.slice(0, 1) }}</span>
              <div class="template-summary__main">
                <h3>{{ detail.name }}</h3>
                <p>{{ detail.course_name }} · {{ levelLabel(detail.training_level) }} · {{ formatDuration(detail.recommended_duration_ms) }}</p>
              </div>
              <div class="template-summary__side">
                <span class="chip chip--muted">三路录制</span>
                <span class="chip chip--muted">可调整学生</span>
              </div>
            </div>
            <div class="config-meta">
              <div><span>课程</span><strong>{{ detail.course_name }}</strong></div>
              <div>
                <span>建议 / 最长</span>
                <strong>{{ formatDuration(detail.recommended_duration_ms) }} / {{ formatDuration(detail.max_duration_ms) }}</strong>
              </div>
              <div><span>训练维度</span><strong>{{ detail.dimensions.map(dimensionLabel).join(' / ') }}</strong></div>
              <div><span>录制</span><strong>摄像头 / 屏幕 / 麦克风</strong></div>
            </div>
            <div class="config-note">
              <AppIcon name="info" />
              <span>时长与权重由教师模板固定，不可在本次训练中修改；参考材料与权重对学生不可见。虚拟学生可在下方调整。</span>
            </div>
          </div>
        </section>

        <section class="config-card">
          <div class="config-card__head">
            <div>
              <h2>虚拟学生</h2>
              <p>人数 1—30；本次训练可调整参数，不影响教师模板本身。</p>
            </div>
            <span class="badge">{{ students.length }} 名</span>
          </div>
          <div class="config-card__body">
            <VirtualStudentEditor v-model="students" />
          </div>
        </section>
      </div>

      <aside>
        <section class="start-card">
          <div class="start-card__head">
            <p class="eyebrow eyebrow--plain">READY TO START</p>
            <h2>开始训练</h2>
            <p>{{ detail.name }}</p>
          </div>
          <dl class="start-list">
            <div class="start-row"><dt>来源</dt><dd>教师模板 · {{ detail.course_name }}</dd></div>
            <div class="start-row"><dt>档位</dt><dd>{{ levelLabel(detail.training_level) }}</dd></div>
            <div class="start-row"><dt>时长</dt><dd>{{ formatDuration(detail.recommended_duration_ms) }}</dd></div>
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
              :disabled="starting"
              @click="start"
            >
              <AppIcon name="play" />{{ starting ? '正在创建课堂…' : '开始训练' }}
            </button>
            <p>点击后会请求设备权限，并开始三路录制</p>
          </div>
        </section>
      </aside>
    </div>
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

@media (max-width: 1180px) {
  .training-config-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
