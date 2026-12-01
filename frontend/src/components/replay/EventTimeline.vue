<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ReplayEvent } from '../../api/replay'
import { formatClock } from '../../utils/replayFormat'

/**
 * Replay event timeline (05B §7.3, 09 §10.4).
 *
 * Events are grouped by the four review filters (teacher / student /
 * discipline / interview). Clicking a row emits its session-relative `at_ms`.
 */
const props = defineProps<{
  events: ReplayEvent[]
}>()

const emit = defineEmits<{
  seek: [atMs: number]
}>()

type EventFilter = 'all' | 'teacher' | 'student' | 'discipline' | 'interview'
type EventCategory = Exclude<EventFilter, 'all'>

const FILTERS: ReadonlyArray<{ key: EventFilter; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'teacher', label: '教师' },
  { key: 'student', label: '学生' },
  { key: 'discipline', label: '纪律' },
  { key: 'interview', label: '面试' },
]

const TYPE_LABELS: Record<string, string> = {
  'teacher.called_on': '点名',
  'teacher.ask_class': '向全班提问',
  'teacher.ask_student_question': '让学生提问',
  'teacher.remind': '提醒纪律',
  'teacher.manage_student': '课堂管理',
  'teacher.mark_answer': '评价回答',
  'teacher.end_dialogue': '结束对话',
  'teacher.end_qa': '结束问答',
  'teacher.marked': '评价回答',
  'teacher.management_action': '课堂管理',
  'teacher.reply': '教师回应',
  'teacher.intent_classified': '意图识别',
  'classroom.question_asked': '提问',
  'classroom.qa_ended': '问答结束',
  'student.hand_raised': '举手',
  'student.hand_lowered': '放下手',
  'student.question': '学生提问',
  'student.answer': '学生回答',
  'student.follow_up': '追问',
  'discipline.event': '纪律事件',
  'classroom.discipline_level_changed': '纪律等级变化',
  'interview.question_shown': '展示题目',
  'interview.answer_started': '开始回答',
  'interview.answer_ended': '结束回答',
  'interview.next_question': '下一题',
  'interview.ended': '面试结束',
  'session.started': '会话开始',
  'session.ended': '会话结束',
  'session.failed': '会话失败',
  'submission.created': '提交',
}

const activeFilter = ref<EventFilter>('all')
const selectedId = ref<string | null>(null)

/** Record-only classifier debug rows; they do not belong to the review timeline. */
const DEBUG_EVENT_TYPES = new Set(['teacher.intent_classified'])

function categoryOf(type: string): EventCategory | null {
  if (type.startsWith('teacher.')) {
    return 'teacher'
  }
  if (type.startsWith('student.')) {
    return 'student'
  }
  if (type.startsWith('discipline.')) {
    return 'discipline'
  }
  if (type.startsWith('interview.')) {
    return 'interview'
  }
  if (type === 'classroom.discipline_level_changed' || type === 'classroom.hand_window_timeout') {
    return 'discipline'
  }
  if (type.startsWith('classroom.') || type.startsWith('dialogue.')) {
    return 'teacher'
  }
  return null
}

const visibleEvents = computed(() =>
  props.events
    .filter((event) => !DEBUG_EVENT_TYPES.has(event.type))
    .filter(
      (event) => activeFilter.value === 'all' || categoryOf(event.type) === activeFilter.value,
    ),
)

interface TimelineGroup {
  key: string
  dialogueId: string | null
  events: ReplayEvent[]
}

function dialogueIdOf(event: ReplayEvent): string | null {
  const value = event.payload?.dialogue_id
  return typeof value === 'string' ? value : null
}

const visibleGroups = computed<TimelineGroup[]>(() => {
  const groups: TimelineGroup[] = []
  for (const event of visibleEvents.value) {
    const dialogueId = dialogueIdOf(event)
    const last = groups[groups.length - 1]
    if (dialogueId && last?.dialogueId === dialogueId) {
      last.events.push(event)
      continue
    }
    groups.push({
      key: `${dialogueId ?? 'event'}-${groups.length}-${event.event_id}`,
      dialogueId,
      events: [event],
    })
  }
  return groups
})

function typeLabel(type: string): string {
  return TYPE_LABELS[type] ?? type
}

function summary(event: ReplayEvent): string {
  const message = event.payload?.message
  if (typeof message === 'string' && message.trim()) {
    return message
  }
  return ''
}

function dotClass(event: ReplayEvent): string {
  const category = categoryOf(event.type)
  if (category === 'teacher') {
    return 'event__dot event__dot--teacher'
  }
  if (category === 'student') {
    return 'event__dot event__dot--student'
  }
  if (category === 'discipline') {
    return 'event__dot event__dot--discipline'
  }
  return 'event__dot'
}

function choose(event: ReplayEvent): void {
  selectedId.value = event.event_id
  emit('seek', event.at_ms)
}
</script>

<template>
  <section class="event-card event-timeline" aria-label="事件时间线" data-testid="event-timeline">
    <div class="event-card__head">
      <strong>课堂事件</strong>
      <span class="badge">{{ visibleEvents.length }} 条</span>
    </div>
    <div class="event-filters" role="group" aria-label="事件筛选">
      <button
        v-for="filter in FILTERS"
        :key="filter.key"
        type="button"
        class="event-filter"
        :class="{ 'is-active': activeFilter === filter.key }"
        :data-testid="`event-filter-${filter.key}`"
        :aria-pressed="activeFilter === filter.key"
        @click="activeFilter = filter.key"
      >
        {{ filter.label }}
      </button>
    </div>

    <p v-if="visibleEvents.length === 0" class="event-timeline__empty field-hint" data-testid="event-empty">
      暂无事件
    </p>
    <div v-else class="event-list">
      <template v-for="group in visibleGroups" :key="group.key">
        <div v-if="group.dialogueId" class="event-timeline__group-head">
          对话 · #{{ group.dialogueId.slice(0, 8) }}
        </div>
        <button
          v-for="event in group.events"
          :key="event.event_id"
          type="button"
          class="event event-timeline__item"
          :class="{ 'is-active': selectedId === event.event_id }"
          :data-testid="`event-item-${event.event_id}`"
          :title="`跳转到 ${formatClock(event.at_ms)}`"
          @click="choose(event)"
        >
          <span class="event__time">{{ formatClock(event.at_ms) }}</span>
          <span :class="dotClass(event)"></span>
          <span class="event__text">
            <strong>{{ typeLabel(event.type) }}</strong>
            <template v-if="summary(event)"> · {{ summary(event) }}</template>
          </span>
        </button>
      </template>
    </div>
  </section>
</template>

<style scoped>
.event-timeline {
  display: flex;
  min-height: 0;
  flex-direction: column;
  flex: none;
}

.event-timeline__item {
  width: 100%;
  border: 0;
  border-bottom: 1px solid var(--stage-line);
  background: transparent;
  text-align: left;
  cursor: pointer;
}

.event-timeline__item:last-child {
  border-bottom: 0;
}

.event-timeline__item:hover .event__text {
  color: var(--stage-text);
}

.event-timeline__item.is-active {
  background: rgba(224, 164, 74, 0.08);
}

.event-timeline__group-head {
  padding: 6px 12px 2px;
  color: var(--stage-faint);
  font-size: 8.5px;
}

.event-timeline__empty {
  margin: 10px 12px;
}
</style>
