<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppDrawer from '../../components/common/AppDrawer.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  createQuestion,
  listCategories,
  listQuestions,
  updateQuestion,
} from './api'
import type { CategoryView, QuestionStatus, QuestionView } from './api'

/** M5 question bank (04 §9), laid out from `question-bank.html`. */

const router = useRouter()

const categories = ref<CategoryView[]>([])
const questions = ref<QuestionView[]>([])
const selectedQuestion = ref<QuestionView | null>(null)
const total = ref(0)
const activeTotal = ref(0)
const inactiveTotal = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(true)
const errorMessage = ref('')

const categoryFilter = ref('')
const statusFilter = ref<'' | QuestionStatus>('')
const keyword = ref('')

const drawerVisible = ref(false)
const saving = ref(false)
const drawerError = ref('')
const editingQuestionId = ref<string | null>(null)
const questionForm = ref({
  categoryId: '',
  stem: '',
  answerPoints: '',
  status: 'active' as QuestionStatus,
})

const pickerVisible = ref(false)
const pickerKeyword = ref('')
const pickerPage = ref(1)
const pickerSize = 8

const confirmTarget = ref<QuestionView | null>(null)
const toggling = ref(false)

const bankTotal = computed(() => activeTotal.value + inactiveTotal.value)

const activeCategories = computed(() =>
  categories.value.filter((category) => category.status === 'active'),
)
const filteredPickerCategories = computed(() => {
  const text = pickerKeyword.value.trim().toLowerCase()
  if (!text) {
    return activeCategories.value
  }
  return activeCategories.value.filter((category) =>
    category.name.toLowerCase().includes(text),
  )
})
const pagedPickerCategories = computed(() => {
  const start = (pickerPage.value - 1) * pickerSize
  return filteredPickerCategories.value.slice(start, start + pickerSize)
})
const selectedCategory = computed(() =>
  categories.value.find((category) => category.category_id === questionForm.value.categoryId),
)
const isEmptyBank = computed(
  () => total.value === 0 && !keyword.value.trim() && !categoryFilter.value && !statusFilter.value,
)

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

async function loadCategories(): Promise<void> {
  try {
    categories.value = await listCategories()
  } catch (error) {
    errorMessage.value = errorText(error, '类别加载失败。')
  }
}

async function loadStats(): Promise<void> {
  try {
    const [active, inactive] = await Promise.all([
      listQuestions({ status: 'active', page: 1, size: 1 }),
      listQuestions({ status: 'inactive', page: 1, size: 1 }),
    ])
    activeTotal.value = active.total
    inactiveTotal.value = inactive.total
  } catch {
    activeTotal.value = 0
    inactiveTotal.value = 0
  }
}

async function loadQuestions(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listQuestions({
      categoryId: categoryFilter.value,
      status: statusFilter.value,
      keyword: keyword.value.trim(),
      page: page.value,
      size: size.value,
    })
    questions.value = result.items
    total.value = result.total
    const current = selectedQuestion.value
    if (!current || !result.items.some((item) => item.question_id === current.question_id)) {
      selectedQuestion.value = result.items[0] ?? null
    }
  } catch (error) {
    errorMessage.value = errorText(error, '题目加载失败。')
  } finally {
    loading.value = false
  }
}

function selectQuestion(question: QuestionView): void {
  selectedQuestion.value = question
}

function formatDateTime(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN')
}

function shortDate(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })
}

function search(): void {
  page.value = 1
  void loadQuestions()
}

function changePage(next: number): void {
  page.value = next
  void loadQuestions()
}

function selectCategory(categoryId: string): void {
  categoryFilter.value = categoryId
  search()
}

function openCreate(): void {
  editingQuestionId.value = null
  drawerError.value = ''
  questionForm.value = {
    categoryId: activeCategories.value[0]?.category_id ?? '',
    stem: '',
    answerPoints: '',
    status: 'active',
  }
  drawerVisible.value = true
}

function openEdit(question: QuestionView): void {
  editingQuestionId.value = question.question_id
  drawerError.value = ''
  questionForm.value = {
    categoryId: question.category_id,
    stem: question.stem,
    answerPoints: question.answer_points,
    status: question.status,
  }
  drawerVisible.value = true
}

function openPicker(): void {
  pickerKeyword.value = ''
  pickerPage.value = 1
  pickerVisible.value = true
}

function selectPickedCategory(category: CategoryView): void {
  questionForm.value.categoryId = category.category_id
  pickerVisible.value = false
}

async function saveQuestion(): Promise<void> {
  if (!questionForm.value.categoryId) {
    drawerError.value = '请选择启用中的类别。'
    return
  }
  if (!questionForm.value.stem.trim()) {
    drawerError.value = '题干不能为空，且不超过 500 字。'
    return
  }
  if (!questionForm.value.answerPoints.trim()) {
    drawerError.value = '答案要点不能为空，且不超过 2000 字。'
    return
  }
  saving.value = true
  drawerError.value = ''
  try {
    if (editingQuestionId.value) {
      await updateQuestion(editingQuestionId.value, {
        category_id: questionForm.value.categoryId,
        stem: questionForm.value.stem.trim(),
        answer_points: questionForm.value.answerPoints.trim(),
        status: questionForm.value.status,
      })
      ElMessage.success('题目已更新')
    } else {
      await createQuestion({
        category_id: questionForm.value.categoryId,
        stem: questionForm.value.stem.trim(),
        answer_points: questionForm.value.answerPoints.trim(),
      })
      ElMessage.success('题目已创建')
    }
    drawerVisible.value = false
    await Promise.all([loadCategories(), loadQuestions(), loadStats()])
  } catch (error) {
    drawerError.value = errorText(error, '保存失败。')
  } finally {
    saving.value = false
  }
}

function requestToggle(question: QuestionView): void {
  if (question.status === 'active') {
    confirmTarget.value = question
    return
  }
  void performToggle(question)
}

async function performToggle(question: QuestionView): Promise<void> {
  const next: QuestionStatus = question.status === 'active' ? 'inactive' : 'active'
  toggling.value = true
  try {
    await updateQuestion(question.question_id, { status: next })
    ElMessage.success(next === 'active' ? '题目已启用' : '题目已停用')
    confirmTarget.value = null
    await Promise.all([loadQuestions(), loadStats()])
  } catch (error) {
    errorMessage.value = errorText(error, '状态更新失败。')
  } finally {
    toggling.value = false
  }
}

function openCategoryManagement(): void {
  void router.push('/teacher/question-bank/categories')
}

onMounted(async () => {
  await Promise.all([loadCategories(), loadQuestions(), loadStats()])
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">QUESTION BANK / 结构化面试题库</p>
        <h1 class="page-title">结构化面试题库</h1>
        <p class="page-lead">本校题库，类别与题目由教师维护；停用题目不会进入 M3 选题列表。学生端永不显示答案要点。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="openCategoryManagement">
          <AppIcon name="layers" />类别管理
        </button>
        <button type="button" class="btn btn--primary" @click="openCreate">
          <AppIcon name="plus" />新增题目
        </button>
      </div>
    </header>

    <div class="stat-strip question-bank-stat-strip">
      <div class="stat">
        <div class="stat__label">题目总数</div>
        <div class="stat__value">{{ bankTotal }}</div>
        <div class="stat__meta">本校题库</div>
      </div>
      <div class="stat">
        <div class="stat__label">启用</div>
        <div class="stat__value question-bank-stat-active">{{ activeTotal }}</div>
        <div class="stat__meta">可被任务选题</div>
      </div>
      <div class="stat">
        <div class="stat__label">停用</div>
        <div class="stat__value">{{ inactiveTotal }}</div>
        <div class="stat__meta">保留历史引用</div>
      </div>
      <div class="stat">
        <div class="stat__label">类别</div>
        <div class="stat__value">{{ categories.length }}</div>
        <div class="stat__meta">按排序展示</div>
      </div>
    </div>

    <ErrorState
      v-if="errorMessage"
      title="题库加载失败"
      :message="errorMessage"
      @retry="loadQuestions"
    />

    <div v-else class="bank-layout">
      <aside class="category-rail">
        <div class="category-rail__head">
          <strong>类别</strong>
          <span class="badge">{{ categories.length }}</span>
        </div>
        <div class="category-list">
          <button
            type="button"
            class="category-item"
            :class="{ 'is-active': categoryFilter === '' }"
            @click="selectCategory('')"
          >
            全部题目 <span>{{ bankTotal }}</span>
          </button>
          <button
            v-for="category in categories"
            :key="category.category_id"
            type="button"
            class="category-item"
            :class="{
              'is-active': categoryFilter === category.category_id,
              'is-muted': category.status !== 'active',
            }"
            @click="selectCategory(category.category_id)"
          >
            {{ category.name }}
            <span v-if="category.status !== 'active'">停用</span>
          </button>
        </div>
        <div class="category-foot">
          <button type="button" class="btn btn--ghost btn--sm btn--block" @click="openCategoryManagement">
            <AppIcon name="settings" />类别管理
          </button>
        </div>
      </aside>

      <section class="question-panel">
        <div class="question-panel__head">
          <label class="input-affix question-panel__search">
            <AppIcon name="search" />
            <input
              v-model="keyword"
              class="input"
              type="search"
              placeholder="搜索题干 / 答案要点"
              aria-label="搜索题目"
              @keyup.enter="search"
            >
          </label>
          <select v-model="statusFilter" class="select" aria-label="题目状态" @change="search">
            <option value="">全部状态</option>
            <option value="active">启用</option>
            <option value="inactive">停用</option>
          </select>
          <span class="spacer"></span>
          <span class="field-hint">按最近更新排序</span>
        </div>

        <LoadingState v-if="loading" text="正在加载题库…" inline />
        <EmptyState
          v-else-if="isEmptyBank"
          description="题库为空。先添加题目或等待种子初始化；题库为空时 M3 不能创建结构化面试任务。"
          icon="message"
        >
          <button type="button" class="btn btn--primary btn--sm" @click="openCreate">添加题目</button>
        </EmptyState>
        <EmptyState v-else-if="questions.length === 0" description="没有匹配的题目" icon="search" />

        <template v-else>
          <div class="question-list">
            <button
              v-for="question in questions"
              :key="question.question_id"
              type="button"
              class="question-row"
              :class="{ 'is-active': selectedQuestion?.question_id === question.question_id }"
              :data-question-status="question.status"
              @click="selectQuestion(question)"
            >
              <span class="question-row__stripe"></span>
              <div class="question-row__main">
                <div class="question-row__top">
                  <strong>{{ question.stem }}</strong>
                  <span :class="question.status === 'active' ? 'badge badge--success' : 'badge'">
                    {{ question.status === 'active' ? '启用' : '停用' }}
                  </span>
                </div>
                <p class="question-row__answer">答案要点：{{ question.answer_points }}</p>
                <div class="question-row__meta">
                  <span>{{ question.category_name }}</span>
                  <span>答案要点 {{ question.answer_points.length }} 字</span>
                </div>
              </div>
              <div class="question-row__side">
                <span>{{ shortDate(question.updated_at) }} 更新</span>
              </div>
            </button>
          </div>

          <div class="list-foot">
            <span class="list-foot__info">
              共 {{ total }} 题 · 显示 {{ total === 0 ? 0 : (page - 1) * size + 1 }}—{{ Math.min(page * size, total) }}
            </span>
            <AppPagination
              v-model:page="page"
              :page-size="size"
              :total="total"
              label="题库分页"
              @update:page="changePage"
            />
          </div>
        </template>
      </section>

      <aside class="preview-panel">
        <template v-if="selectedQuestion">
          <div class="preview-panel__head">
            <strong>题目预览</strong>
            <span :class="selectedQuestion.status === 'active' ? 'badge badge--success' : 'badge'">
              {{ selectedQuestion.status === 'active' ? '启用' : '停用' }}
            </span>
          </div>
          <div class="preview-panel__body">
            <p class="preview-stem">{{ selectedQuestion.stem }}</p>
            <div class="preview-tags">
              <span class="chip chip--muted">{{ selectedQuestion.category_name }}</span>
              <span class="chip chip--muted">答案要点 {{ selectedQuestion.answer_points.length }} 字</span>
            </div>
            <div class="preview-section">
              <div class="preview-section__label">
                <AppIcon name="lock" />答案要点 · 仅教师可见
              </div>
              <p class="preview-answer">{{ selectedQuestion.answer_points }}</p>
            </div>
            <dl class="preview-meta">
              <div><dt>创建时间</dt><dd>{{ formatDateTime(selectedQuestion.created_at) }}</dd></div>
              <div><dt>最近更新</dt><dd>{{ formatDateTime(selectedQuestion.updated_at) }}</dd></div>
            </dl>
            <div class="preview-note">
              <AppIcon name="info" />
              <span>学生端不显示题干之外的答案要点与权重；题目停用不影响历史任务快照。</span>
            </div>
          </div>
          <div class="preview-panel__foot">
            <button type="button" class="btn btn--secondary btn--sm" @click="openEdit(selectedQuestion)">
              <AppIcon name="edit" />编辑
            </button>
            <button
              type="button"
              class="btn btn--ghost btn--sm"
              @click="requestToggle(selectedQuestion)"
            >
              {{ selectedQuestion.status === 'active' ? '停用' : '启用' }}
            </button>
          </div>
        </template>
        <EmptyState v-else description="选择题目查看答案要点预览" icon="message" />
      </aside>
    </div>

    <AppDrawer
      v-model="drawerVisible"
      :title="editingQuestionId ? '编辑题目' : '新增题目'"
      subtitle="本校题库 · 答案要点必填"
    >
      <div v-if="drawerError" class="alert alert--danger drawer-alert" role="alert">
        <AppIcon name="alert-triangle" />
        <div><span>{{ drawerError }}</span></div>
      </div>
      <div class="field">
        <span class="label">类别 <span class="req">*</span></span>
        <button type="button" class="btn btn--secondary btn--block category-pick-button" @click="openPicker">
          <span class="row" style="gap: 6px">
            <AppIcon name="layers" />
            <span>{{ selectedCategory?.name ?? '选择类别' }}</span>
          </span>
          <AppIcon name="chevron-down" />
        </button>
        <span class="field-hint">从本校题库类别仓库中选择；停用类别不可选。</span>
      </div>
      <label class="field drawer-field">
        <span class="label">题干 <span class="req">*</span></span>
        <textarea
          v-model="questionForm.stem"
          class="textarea"
          rows="3"
          maxlength="500"
          placeholder="请输入题干"
        ></textarea>
        <span class="field-hint">最多 500 字；学生端只显示题干。</span>
      </label>
      <label class="field drawer-field">
        <span class="label">答案要点 <span class="req">*</span></span>
        <textarea
          v-model="questionForm.answerPoints"
          class="textarea"
          rows="6"
          maxlength="2000"
          placeholder="请输入答案要点"
        ></textarea>
        <span class="field-hint">最多 2000 字；教师可见，学生端永不返回。</span>
      </label>
      <div v-if="editingQuestionId" class="field drawer-field">
        <span class="label">状态</span>
        <div class="segmented">
          <button
            type="button"
            :aria-selected="questionForm.status === 'active'"
            @click="questionForm.status = 'active'"
          >
            启用
          </button>
          <button
            type="button"
            :aria-selected="questionForm.status === 'inactive'"
            @click="questionForm.status = 'inactive'"
          >
            停用
          </button>
        </div>
      </div>
      <div class="alert alert--info drawer-field">
        <AppIcon name="info" />
        <div><span>停用题目不会进入 M3 选题列表，但已经发布的任务仍保留题目快照。</span></div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="drawerVisible = false">取消</button>
        <button type="button" class="btn btn--primary" :disabled="saving" @click="saveQuestion">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </template>
    </AppDrawer>

    <AppModal
      v-model="pickerVisible"
      title="选择类别"
      subtitle="本校题库 · 停用类别不可选"
      wide
    >
      <div class="category-picker__search">
        <label class="input-affix">
          <AppIcon name="search" />
          <input
            v-model="pickerKeyword"
            class="input"
            type="search"
            placeholder="搜索类别名称"
            aria-label="搜索类别"
            @input="pickerPage = 1"
          >
        </label>
        <button type="button" class="btn btn--ghost btn--sm" @click="openCategoryManagement">管理类别</button>
      </div>
      <EmptyState v-if="pagedPickerCategories.length === 0" description="没有匹配的启用类别" icon="layers" />
      <div v-else class="category-picker__list" role="listbox" aria-label="类别列表">
        <button
          v-for="category in pagedPickerCategories"
          :key="category.category_id"
          type="button"
          class="category-pick"
          :class="{ 'is-selected': questionForm.categoryId === category.category_id }"
          role="option"
          :aria-selected="questionForm.categoryId === category.category_id"
          @click="selectPickedCategory(category)"
        >
          <span class="radio-dot" aria-hidden="true"></span>
          <div class="category-pick__main">
            <strong>{{ category.name }}</strong>
            <span>排序 {{ category.sort_order }}</span>
          </div>
        </button>
      </div>
      <div class="category-picker__foot">
        <span class="pagination__info">共 {{ filteredPickerCategories.length }} 个类别 · 第 {{ pickerPage }} / {{ Math.max(1, Math.ceil(filteredPickerCategories.length / pickerSize)) }} 页</span>
        <AppPagination
          v-model:page="pickerPage"
          :page-size="pickerSize"
          :total="filteredPickerCategories.length"
          label="类别分页"
        />
      </div>
      <template #footer>
        <button type="button" class="btn btn--ghost" @click="openCategoryManagement">
          <AppIcon name="settings" />类别管理
        </button>
        <button type="button" class="btn btn--secondary" @click="pickerVisible = false">取消</button>
      </template>
    </AppModal>

    <AppModal
      :model-value="confirmTarget !== null"
      title="停用题目"
      subtitle="停用后 M3 结构化面试选题不再展示该题。"
      @update:model-value="confirmTarget = null"
    >
      <div class="alert alert--info">
        <AppIcon name="info" />
        <div>
          题目「<strong>{{ confirmTarget?.stem }}</strong>」停用后，已发布任务中的题目快照不受影响。
        </div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="confirmTarget = null">取消</button>
        <button type="button" class="btn btn--danger-solid" :disabled="toggling" @click="confirmTarget && performToggle(confirmTarget)">
          {{ toggling ? '处理中…' : '停用' }}
        </button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/question-bank.css"></style>

<style scoped>
.question-bank-stat-strip {
  margin-bottom: 20px;
}

.question-bank-stat-active {
  color: var(--success);
}

.question-panel__search {
  flex: 1;
  max-width: 320px;
}

.category-pick-button {
  justify-content: space-between;
}

.drawer-field {
  margin-top: 16px;
}

.drawer-alert {
  margin-bottom: 14px;
}

.category-pick {
  width: 100%;
  background: transparent;
  text-align: left;
}

.category-item.is-muted {
  opacity: 0.55;
}
</style>
