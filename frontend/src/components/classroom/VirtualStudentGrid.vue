<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from '../common/AppIcon.vue'
import VirtualStudentCard from './VirtualStudentCard.vue'
import type { ClassroomStudentState } from '../../utils/classroomReducer'

/**
 * Virtual-student sidebar (09 §6.5). Cards render only the public projection;
 * selecting a student is page state, so the grid just forwards the event.
 */
const props = defineProps<{
  students: ClassroomStudentState[]
  selectedId?: string | null
  disabled?: boolean
}>()

const emit = defineEmits<{
  select: [studentId: string]
}>()

const handRaised = computed(
  () => props.students.filter((student) => student.state === 'hand_raised').length,
)
</script>

<template>
  <div class="virtual-student-grid">
    <div class="virtual-student-grid__toolbar">
      <span class="field-hint">点击学生可点名 / 查看状态</span>
      <span v-if="handRaised > 0" class="badge badge--warning">{{ handRaised }} 人举手</span>
      <span v-else class="badge badge--outline">{{ students.length }} 名学生</span>
    </div>

    <p v-if="students.length === 0" class="field-hint virtual-student-grid__empty">暂无虚拟学生</p>

    <div v-else class="virtual-student-grid__list">
      <VirtualStudentCard
        v-for="student in students"
        :key="student.virtual_student_id"
        :student="student"
        :selected="student.virtual_student_id === selectedId"
        :disabled="disabled"
        @select="emit('select', $event)"
      />
    </div>

    <div class="alert alert--note virtual-student-grid__note">
      <AppIcon name="info" />
      <div><span>纪律与互动事件会写入课堂时间线，回看时可定位。</span></div>
    </div>
  </div>
</template>

<style scoped>
.virtual-student-grid {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 8px;
}

.virtual-student-grid__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 2px;
}

.virtual-student-grid__toolbar .field-hint {
  font-size: 8.5px;
}

.virtual-student-grid__list {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 8px;
}

.virtual-student-grid__empty {
  margin: 12px 0;
}

.virtual-student-grid__note {
  margin-top: 4px;
  padding: 9px 10px;
  border-left-color: var(--stage-amber);
  background: rgba(224, 164, 74, 0.08);
}

.virtual-student-grid__note :deep(span) {
  font-size: 8.5px;
  line-height: 1.55;
}
</style>
