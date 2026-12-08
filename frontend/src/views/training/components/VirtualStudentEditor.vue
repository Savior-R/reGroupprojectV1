<script setup lang="ts">
import AppIcon from '../../../components/common/AppIcon.vue'
import { newStudent, randomizeStudents } from '../students'
import type { EditableStudent } from '../types'

/** Editable virtual-student group shared by template and free-training config (08 §5.2). */

const model = defineModel<EditableStudent[]>({ required: true })

const props = withDefaults(defineProps<{ disabled?: boolean }>(), {
  disabled: false,
})

const AVATARS = ['avatar-01', 'avatar-02', 'avatar-03', 'avatar-04', 'avatar-05', 'avatar-06']

type RatioKey =
  | 'activity'
  | 'question_rate'
  | 'ability'
  | 'attention_baseline'
  | 'discipline_probability'

const RATIOS: Array<{ key: RatioKey; label: string }> = [
  { key: 'activity', label: '活跃' },
  { key: 'question_rate', label: '提问' },
  { key: 'ability', label: '能力' },
  { key: 'attention_baseline', label: '注意' },
  { key: 'discipline_probability', label: '纪律' },
]

const TONES = ['avatar--cinnabar', 'avatar--gold', 'avatar--blue', 'avatar--ink']

function addStudent(): void {
  if (model.value.length >= 30) {
    return
  }
  model.value = [...model.value, newStudent(model.value.length + 1)]
}

function removeStudent(index: number): void {
  if (model.value.length <= 1) {
    return
  }
  model.value = model.value
    .filter((_, position) => position !== index)
    .map((student, position) => ({
      ...student,
      seat_no: position + 1,
      sort_order: position + 1,
    }))
}

function randomize(): void {
  model.value = randomizeStudents(model.value)
}

function ratioValue(student: EditableStudent, key: RatioKey): number {
  return student[key]
}

function setRatio(student: EditableStudent, key: RatioKey, value: number): void {
  student[key] = value
}

function percent(value: number): number {
  return Math.round(value * 100)
}

function tone(index: number): string {
  return TONES[index % TONES.length]
}
</script>

<template>
  <div class="student-editor">
    <div class="student-grid">
      <article v-for="(student, index) in model" :key="student.key" class="student-config-card">
        <div class="student-config-card__head">
          <span class="avatar avatar--sm" :class="tone(index)">
            {{ student.name.slice(0, 1) || '?' }}
          </span>
          <div class="student-config-card__main">
            <strong>{{ student.name || `学生 ${index + 1}` }}</strong>
            <span>活跃度 {{ percent(student.activity) }}% · 提问率 {{ percent(student.question_rate) }}%</span>
          </div>
          <button
            type="button"
            class="btn btn--ghost btn--xs"
            :disabled="props.disabled || model.length <= 1"
            @click="removeStudent(index)"
          >
            <AppIcon name="trash" />删除
          </button>
        </div>

        <div class="student-config-card__fields">
          <div class="slider-row">
            <label :for="`${student.key}-name`">姓名</label>
            <input
              :id="`${student.key}-name`"
              v-model="student.name"
              class="input student-name-input"
              maxlength="20"
              :disabled="props.disabled"
            >
          </div>
          <div class="slider-row">
            <label :for="`${student.key}-avatar`">头像</label>
            <select
              :id="`${student.key}-avatar`"
              v-model="student.avatar"
              class="select student-avatar-select"
              :disabled="props.disabled"
            >
              <option v-for="avatar in AVATARS" :key="avatar" :value="avatar">{{ avatar }}</option>
            </select>
          </div>
          <div
            v-for="ratio in RATIOS"
            :key="ratio.key"
            class="slider-row"
          >
            <label :for="`${student.key}-${ratio.key}`">{{ ratio.label }}</label>
            <input
              :id="`${student.key}-${ratio.key}`"
              type="range"
              min="0"
              max="1"
              step="0.05"
              :disabled="props.disabled"
              :value="ratioValue(student, ratio.key)"
              @input="setRatio(student, ratio.key, Number(($event.target as HTMLInputElement).value))"
            >
            <output>{{ percent(ratioValue(student, ratio.key)) }}</output>
          </div>
          <label class="student-personality">
            <span>个性文本（≤ 500 字）</span>
            <textarea
              v-model="student.personality_text"
              class="textarea"
              rows="2"
              maxlength="500"
              :disabled="props.disabled"
              placeholder="例如：性格外向，喜欢回答问题，但容易走神"
            ></textarea>
          </label>
        </div>
      </article>
    </div>

    <div class="student-toolbar">
      <span>当前 {{ model.length }} / 30 人 · 参数以百分比显示</span>
      <div class="student-toolbar__actions">
        <button type="button" class="btn btn--ghost btn--sm" :disabled="props.disabled" @click="randomize">
          <AppIcon name="refresh" />随机姓名 / 头像
        </button>
        <button
          type="button"
          class="btn btn--secondary btn--sm"
          :disabled="props.disabled || model.length >= 30"
          @click="addStudent"
        >
          <AppIcon name="plus" />添加学生
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.student-editor {
  display: grid;
  gap: 14px;
}

.student-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.student-config-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--surface);
}

.student-config-card__head {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--line);
  background: var(--paper-0);
}

.student-config-card__main {
  min-width: 0;
  flex: 1;
}

.student-config-card__main strong {
  display: block;
  color: var(--text);
  font-size: 11px;
  font-weight: 600;
}

.student-config-card__main span {
  display: block;
  margin-top: 1px;
  overflow: hidden;
  color: var(--text-3);
  font-size: 8.5px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.student-config-card__fields {
  display: grid;
  gap: 7px;
  padding: 11px 12px;
}

.slider-row {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) 28px;
  align-items: center;
  gap: 7px;
}

.slider-row label {
  color: var(--text-3);
  font-size: 9px;
}

.slider-row input[type="range"] {
  width: 100%;
  height: 3px;
  border-radius: 2px;
  background: var(--paper-3);
  appearance: none;
}

.slider-row input[type="range"]::-webkit-slider-thumb {
  width: 12px;
  height: 12px;
  border: 2px solid var(--surface);
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 0 1px var(--brand);
  appearance: none;
}

.slider-row output {
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: 9px;
  text-align: right;
}

.student-name-input,
.student-avatar-select {
  height: 30px;
  padding: 0 8px;
  font-size: 10.5px;
}

.student-avatar-select {
  background-position:
    calc(100% - 12px) 12px,
    calc(100% - 7px) 12px;
}

.student-personality {
  display: grid;
  gap: 4px;
  margin-top: 3px;
  color: var(--text-3);
  font-size: 9px;
}

.student-personality .textarea {
  min-height: 52px;
  font-size: 10.5px;
}

.student-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--text-3);
  font-size: 9.5px;
}

.student-toolbar__actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

@media (max-width: 1180px) {
  .student-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .student-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .student-toolbar {
    flex-direction: column;
    align-items: flex-start;
  }
}
</style>
