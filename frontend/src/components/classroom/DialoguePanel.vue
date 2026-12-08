<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { getTexts } from '../../api/replay'
import type { SessionText } from '../../api/replay'
import type { ClassroomStudentState } from '../../utils/classroomReducer'

/**
 * Live classroom dialogue panel (05A §6, 09 §6.5).
 *
 * Student/teacher text is persisted server-side and exposed by `/texts`; the
 * control events only carry text ids, so the panel refetches when the parent
 * bumps `refreshToken`. The live ASR tail is rendered separately until the
 * final row is persisted.
 */
const props = withDefaults(
  defineProps<{
    sessionId: string
    students: Record<string, ClassroomStudentState>
    liveText?: string
    refreshToken?: number
    active?: boolean
  }>(),
  {
    liveText: '',
    refreshToken: 0,
    active: true,
  },
)

const texts = ref<SessionText[]>([])
const loading = ref(false)
const error = ref('')
const scroller = ref<HTMLElement | null>(null)
let loadGeneration = 0

const visibleTexts = computed(() =>
  texts.value
    .filter((text) => text.text.trim().length > 0)
    .slice(-100)
    .sort((left, right) => left.at_ms - right.at_ms),
)

interface DialogueGroup {
  key: string
  dialogueId: string | null
  turn: number | null
  texts: SessionText[]
}

const dialogueGroups = computed<DialogueGroup[]>(() => {
  const groups: DialogueGroup[] = []
  let current: DialogueGroup | null = null
  for (const text of visibleTexts.value) {
    if (text.dialogue_id && current?.dialogueId === text.dialogue_id) {
      current.texts.push(text)
      current.turn = Math.max(current.turn ?? 1, text.turn ?? 1)
      continue
    }
    current = {
      key: text.dialogue_id ?? `solo-${text.id}`,
      dialogueId: text.dialogue_id ?? null,
      turn: text.turn ?? null,
      texts: [text],
    }
    groups.push(current)
  }
  return groups
})

function dialogueLabel(group: DialogueGroup): string {
  return `对话 · 第 ${group.turn ?? 1} 轮`
}

function speakerName(text: SessionText): string {
  if (text.speaker_type === 'teacher' || text.speaker_type === 'examiner') {
    return text.speaker_type === 'examiner' ? '考官' : '教师'
  }
  if (text.speaker_type === 'student' || text.speaker_type === 'candidate') {
    if (text.speaker_type === 'candidate') {
      return '考生'
    }
    const student = text.speaker_ref ? props.students[text.speaker_ref] : null
    return student?.name ?? '学生'
  }
  return text.speaker_type || '对话'
}

function speakerInitial(text: SessionText): string {
  const name = speakerName(text)
  return name === '教师' || name === '考官' ? '师' : name.slice(0, 1)
}

function lineClass(text: SessionText): string {
  if (text.speaker_type === 'teacher' || text.speaker_type === 'examiner') {
    return 'dialogue-line dialogue-line--teacher'
  }
  if (text.speaker_type === 'student' || text.speaker_type === 'candidate') {
    return 'dialogue-line dialogue-line--student'
  }
  return 'dialogue-line dialogue-line--system'
}

function kindLabel(text: SessionText): string {
  switch (text.kind) {
    case 'question':
      return '提问'
    case 'answer':
      return '回答'
    case 'follow_up':
      return '追问'
    default:
      return ''
  }
}

function formatTime(atMs: number): string {
  const total = Math.max(0, Math.floor(atMs / 1000))
  const minutes = Math.floor(total / 60)
  const seconds = total % 60
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

async function load(): Promise<void> {
  if (!props.sessionId) {
    return
  }
  const generation = ++loadGeneration
  loading.value = texts.value.length === 0
  error.value = ''
  try {
    const result = await getTexts(props.sessionId)
    if (generation !== loadGeneration) {
      return
    }
    texts.value = result
    await nextTick()
    if (scroller.value) {
      scroller.value.scrollTop = scroller.value.scrollHeight
    }
  } catch {
    if (generation === loadGeneration) {
      error.value = '对话记录加载失败'
    }
  } finally {
    if (generation === loadGeneration) {
      loading.value = false
    }
  }
}

watch(
  () => props.refreshToken,
  () => {
    void load()
  },
)

watch(
  () => props.liveText,
  async () => {
    await nextTick()
    if (scroller.value) {
      scroller.value.scrollTop = scroller.value.scrollHeight
    }
  },
)

let pollTimer: number | null = null

onMounted(() => {
  if (!props.active) {
    return
  }
  void load()
  pollTimer = window.setInterval(() => {
    void load()
  }, 2_000)
})

onBeforeUnmount(() => {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
})
</script>

<template>
  <div class="dialogue-panel" data-testid="dialogue-panel" aria-label="课堂对话">
    <div class="dialogue-live">实时转写中 · 仅本人与课程老师组可见</div>

    <div v-if="error" class="alert alert--warning dialogue-panel__state">
      {{ error }}
    </div>
    <p v-else-if="loading" class="field-hint dialogue-panel__state">加载对话…</p>
    <p v-else-if="visibleTexts.length === 0 && !liveText" class="field-hint dialogue-panel__state">
      提问后，教师和学生的对话会显示在这里
    </p>

    <div ref="scroller" class="dialogue-panel__scroll">
      <section
        v-for="group in dialogueGroups"
        :key="group.key"
        class="dialogue-group"
        :data-dialogue-id="group.dialogueId ?? undefined"
      >
        <header v-if="group.dialogueId" class="dialogue-group__head">
          {{ dialogueLabel(group) }}
        </header>
        <article
          v-for="text in group.texts"
          :key="text.id"
          :class="lineClass(text)"
        >
          <span class="avatar avatar--sm">{{ speakerInitial(text) }}</span>
          <div class="dialogue-line__body">
            <div class="dialogue-line__head">
              <strong>{{ speakerName(text) }}</strong>
              <span v-if="kindLabel(text)" class="badge badge--outline dialogue-panel__kind">{{ kindLabel(text) }}</span>
              <span v-if="text.turn" class="dialogue-panel__turn">第 {{ text.turn }} 轮</span>
              <span>{{ formatTime(text.at_ms) }}</span>
            </div>
            <p class="dialogue-line__text">{{ text.text }}</p>
          </div>
        </article>
      </section>

      <article v-if="liveText" class="dialogue-line dialogue-line--teacher dialogue-line--live">
        <span class="avatar avatar--sm">师</span>
        <div class="dialogue-line__body">
          <div class="dialogue-line__head">
            <strong>教师</strong>
            <span class="badge badge--warning dialogue-panel__kind">识别中</span>
          </div>
          <p class="dialogue-line__text">{{ liveText }}</p>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.dialogue-panel {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 8px;
}

.dialogue-panel__state {
  margin: 0;
  font-size: 10px;
}

.dialogue-panel__scroll {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
}

.dialogue-group {
  margin-bottom: 8px;
}

.dialogue-group__head {
  margin: 2px 0 7px;
  color: var(--stage-faint);
  font-size: 8.5px;
}

.dialogue-panel__kind {
  height: 16px;
  padding: 0 5px;
  font-size: 8px;
}

.dialogue-panel__turn {
  color: var(--stage-faint);
  font-size: 8px;
}

.dialogue-line--live {
  margin-top: 6px;
}

.dialogue-line--live .dialogue-line__text {
  color: var(--stage-amber);
}
</style>
