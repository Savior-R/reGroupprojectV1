<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDatePicker,
  ElDialog,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElOption,
  ElSelect,
} from 'element-plus'
import { addTeacher, createCourse } from '../../api/courses'
import type { CourseDetailView } from '../../api/courses'
import { listPublicMajors } from '../../api/auth'
import type { MajorView } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'
import { ApiError } from '../../types/api'

/**
 * 独立创建课程页（M2-F-01，原型 teacher-course-create.html，布局 B）。
 *
 * 契约边界：`POST /courses` 只接受 `{name, major_ids, end_at}`，创建者自动成为
 * owner，学校与专业范围创建后不可改。原型中的课程代码 / 学期 / 简介 / 加入方式
 * 后端没有对应字段，本页不渲染，避免造假数据。
 *
 * 老师组：后端没有教师检索接口（只有管理员的 `/admin/teachers`），因此额外成员
 * 按仓库既有做法输入教师账号 UUID，创建成功后调用 `POST /courses/{id}/teachers`。
 */

const router = useRouter()
const auth = useAuthStore()

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const name = ref('')
const majorIds = ref<string[]>([])
const endAt = ref('')
const teacherIds = ref<string[]>([])
const teacherInput = ref('')
const submitting = ref(false)
const errorMessage = ref('')
const confirmVisible = ref(false)

const majors = ref<MajorView[]>([])
const majorsLoading = ref(false)
const majorsError = ref('')

const ownerId = computed(() => auth.accountId || '—')

const majorNames = computed(() =>
  majorIds.value
    .map((id) => majors.value.find((major) => major.id === id)?.name || id)
    .join('、'),
)

const teacherCount = computed(() => teacherIds.value.length + 1)

const endDateText = computed(() => (endAt.value ? new Date(endAt.value).toLocaleDateString() : '未设置'))

async function loadMajors(): Promise<void> {
  if (!auth.schoolId) {
    majorsError.value = '当前账号缺少学校信息，无法加载专业列表'
    return
  }
  majorsLoading.value = true
  majorsError.value = ''
  try {
    majors.value = await listPublicMajors(auth.schoolId)
    if (majors.value.length === 0) {
      majorsError.value = '本校还没有配置专业，请先在组织管理中新增专业'
    }
  } catch (error) {
    majorsError.value = error instanceof ApiError
      ? `专业列表加载失败：${error.message}`
      : '专业列表加载失败'
  } finally {
    majorsLoading.value = false
  }
}

function addTeacherById(): void {
  const value = teacherInput.value.trim()
  if (!value) {
    return
  }
  if (!UUID_PATTERN.test(value)) {
    ElMessage.warning('教师账号需为 UUID 格式，例如 00000000-0000-0000-0000-000000000010')
    return
  }
  if (value === auth.accountId || teacherIds.value.includes(value)) {
    ElMessage.warning('该教师已在老师组中')
    return
  }
  teacherIds.value = [...teacherIds.value, value]
  teacherInput.value = ''
}

function removeTeacher(id: string): void {
  teacherIds.value = teacherIds.value.filter((item) => item !== id)
}

function validate(): string {
  if (!name.value.trim()) {
    return '请填写课程名称'
  }
  if (majorIds.value.length === 0) {
    return '请至少选择一个专业'
  }
  return ''
}

function openConfirm(): void {
  errorMessage.value = validate()
  if (errorMessage.value) {
    return
  }
  confirmVisible.value = true
}

async function submit(): Promise<void> {
  submitting.value = true
  errorMessage.value = ''
  try {
    const course: CourseDetailView = await createCourse({
      name: name.value.trim(),
      major_ids: [...majorIds.value],
      end_at: endAt.value || null,
    })
    // 额外老师组创建后逐个添加；单个失败不影响课程本身，向用户如实汇报。
    const failed: string[] = []
    for (const id of teacherIds.value) {
      try {
        await addTeacher(course.id, id)
      } catch (error) {
        failed.push(`${id}（${error instanceof ApiError ? error.message : '添加失败'}）`)
      }
    }
    confirmVisible.value = false
    if (failed.length > 0) {
      ElMessage.warning(`课程已创建，但部分老师添加失败：${failed.join('、')}`)
    } else {
      ElMessage.success('课程已创建')
    }
    void router.push(`/courses/${course.id}`)
  } catch (error) {
    errorMessage.value = error instanceof ApiError
      ? `${error.message}（${error.code}）`
      : '创建课程失败'
  } finally {
    submitting.value = false
  }
}

function backToList(): void {
  void router.push('/courses')
}

onMounted(loadMajors)
</script>

<template>
  <div class="course-create">
    <div class="course-create__top">
      <div>
        <p class="course-create__eyebrow">CREATE COURSE / 创建课程</p>
        <h1>创建学生课程</h1>
        <p class="course-create__lead">
          为在课学生创建课程，设置专业范围、老师组与结束日期。创建后课程立即启用，学生可在课程列表中看到并加入。
        </p>
      </div>
      <ElButton @click="backToList">返回课程</ElButton>
    </div>

    <div class="course-create__layout">
      <div class="course-create__main">
        <ElCard class="course-create__section">
          <template #header>
            <h2>基本信息</h2>
            <p class="course-create__hint">课程名称创建后仍可修改。</p>
          </template>
          <ElForm label-position="top">
            <ElFormItem label="课程名称" required>
              <ElInput
                v-model="name"
                maxlength="150"
                show-word-limit
                placeholder="如：2026 级语文教学论"
              />
            </ElFormItem>
          </ElForm>
        </ElCard>

        <ElCard class="course-create__section">
          <template #header>
            <h2>学生范围</h2>
            <p class="course-create__hint">选择课程面向的专业与结课日期；专业范围用于课程分类与教师校验，学生可跨专业加入。</p>
          </template>
          <ElForm label-position="top">
            <ElFormItem label="专业范围" required>
              <ElSelect
                v-model="majorIds"
                multiple
                filterable
                :loading="majorsLoading"
                :disabled="majorsLoading || majors.length === 0"
                placeholder="选择一个或多个专业"
                style="width: 100%"
              >
                <ElOption
                  v-for="major in majors"
                  :key="major.id"
                  :label="major.name"
                  :value="major.id"
                  :disabled="major.active === false"
                />
              </ElSelect>
              <p class="course-create__hint">
                至少选择一个专业；停用专业不可选，创建后不可修改。
              </p>
              <p v-if="majorsError" class="course-create__error">{{ majorsError }}</p>
            </ElFormItem>
            <ElFormItem label="结束日期">
              <ElDatePicker
                v-model="endAt"
                type="date"
                value-format="YYYY-MM-DDTHH:mm:ss[Z]"
                placeholder="不填则不设置结课日期"
                style="width: 100%"
              />
            </ElFormItem>
          </ElForm>
        </ElCard>

        <ElCard class="course-create__section">
          <template #header>
            <h2>老师组</h2>
            <p class="course-create__hint">课程创建者默认为 owner；可添加本专业教师共同管理课程。</p>
          </template>
          <div class="course-create__member">
            <span class="course-create__avatar">{{ ownerId.slice(0, 1).toUpperCase() }}</span>
            <div class="course-create__member-info">
              <strong>创建者（我）</strong>
              <span class="course-create__hint">{{ ownerId }}</span>
            </div>
            <ElTag size="small" type="warning">owner</ElTag>
          </div>
          <div v-for="id in teacherIds" :key="id" class="course-create__member">
            <span class="course-create__avatar">{{ id.slice(0, 1).toUpperCase() }}</span>
            <div class="course-create__member-info">
              <strong>{{ id }}</strong>
              <span class="course-create__hint">可管理课程与评分</span>
            </div>
            <ElButton link type="danger" @click="removeTeacher(id)">移除</ElButton>
          </div>
          <div class="course-create__add">
            <ElInput
              v-model="teacherInput"
              placeholder="输入教师账号 UUID"
              @keyup.enter="addTeacherById"
            />
            <ElButton @click="addTeacherById">添加</ElButton>
          </div>
          <p class="course-create__hint">
            老师组可创建任务、评分与查看统计；管理员不参与课程任务与评测。
          </p>
        </ElCard>

        <ElCard class="course-create__section">
          <template #header>
            <h2>课程预览</h2>
            <p class="course-create__hint">创建后学生看到的课程摘要。</p>
          </template>
          <dl class="course-create__preview">
            <div><dt>课程名称</dt><dd>{{ name || '—' }}</dd></div>
            <div><dt>专业范围</dt><dd>{{ majorNames || '—' }}</dd></div>
            <div><dt>老师组</dt><dd>{{ teacherCount === 1 ? '仅创建者' : `创建者 + ${teacherIds.length} 人` }}</dd></div>
            <div><dt>结束日期</dt><dd>{{ endDateText }}</dd></div>
          </dl>
        </ElCard>
      </div>

      <aside class="course-create__side">
        <ElCard class="course-create__summary">
          <template #header>
            <p class="course-create__eyebrow">COURSE SUMMARY</p>
            <h2>课程摘要</h2>
            <p class="course-create__hint">创建后立即启用</p>
          </template>
          <dl class="course-create__summary-list">
            <div><dt>课程名称</dt><dd>{{ name || '—' }}</dd></div>
            <div><dt>专业范围</dt><dd>{{ majorNames || '—' }}</dd></div>
            <div><dt>老师组</dt><dd>{{ teacherCount }} 人</dd></div>
            <div><dt>结束日期</dt><dd>{{ endDateText }}</dd></div>
          </dl>
          <ElButton type="primary" class="course-create__primary" :disabled="majors.length === 0" @click="openConfirm">
            创建课程
          </ElButton>
          <ElButton class="course-create__primary" text @click="backToList">取消</ElButton>
          <p class="course-create__hint">创建后可在课程详情继续维护老师组、学生与任务。</p>
        </ElCard>
      </aside>
    </div>

    <ElAlert v-if="errorMessage" class="course-create__alert" type="error" :closable="false" show-icon :title="errorMessage" />

    <ElDialog v-model="confirmVisible" title="创建课程？" width="480px">
      <p class="course-create__hint">创建后立即启用，学生可在课程列表中看到。</p>
      <ul class="course-create__check">
        <li>课程名称：{{ name }}</li>
        <li>专业范围：{{ majorNames }}</li>
        <li>老师组：{{ teacherCount }} 人</li>
        <li>结束日期：{{ endDateText }}</li>
      </ul>
      <p class="course-create__hint">
        创建后学生即可加入；专业范围与老师组可在课程详情继续维护。
      </p>
      <template #footer>
        <ElButton @click="confirmVisible = false">返回修改</ElButton>
        <ElButton type="primary" :loading="submitting" @click="submit">确认创建</ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<style scoped>
.course-create {
  max-width: 1120px;
  margin: 0 auto;
  padding: 24px;
}

.course-create__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
}

.course-create__eyebrow {
  margin: 0 0 4px;
  font-size: 12px;
  letter-spacing: 0.08em;
  opacity: 0.6;
}

.course-create__top h1 {
  margin: 0;
  font-size: 24px;
}

.course-create__lead {
  margin: 8px 0 0;
  font-size: 13px;
  opacity: 0.75;
}

.course-create__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 16px;
  align-items: start;
}

.course-create__main,
.course-create__side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.course-create__side {
  position: sticky;
  top: 16px;
}

.course-create__section h2,
.course-create__summary h2 {
  margin: 0;
  font-size: 16px;
}

.course-create__hint {
  margin: 4px 0 0;
  font-size: 12px;
  opacity: 0.65;
}

.course-create__error {
  margin: 6px 0 0;
  color: var(--el-color-danger);
  font-size: 13px;
}

.course-create__member {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.course-create__member-info {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  font-size: 13px;
}

.course-create__member-info strong {
  font-size: 14px;
}

.course-create__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: var(--el-fill-color);
  font-size: 14px;
}

.course-create__add {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}

.course-create__preview,
.course-create__summary-list {
  margin: 0;
}

.course-create__preview div,
.course-create__summary-list div {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}

.course-create__preview dt,
.course-create__summary-list dt {
  opacity: 0.7;
}

.course-create__preview dd,
.course-create__summary-list dd {
  margin: 0;
  text-align: right;
}

.course-create__primary {
  width: 100%;
  margin-top: 12px;
}

.course-create__alert {
  margin-top: 16px;
}

.course-create__check {
  margin: 12px 0;
  padding-left: 20px;
  font-size: 13px;
  line-height: 1.9;
}

@media (max-width: 900px) {
  .course-create__layout {
    grid-template-columns: 1fr;
  }

  .course-create__side {
    position: static;
  }
}
</style>
