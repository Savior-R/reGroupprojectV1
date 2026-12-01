<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import AppDrawer from '../../components/common/AppDrawer.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { ApiError } from '../../types/api'
import {
  createCategory,
  listCategories,
  listQuestions,
  updateCategory,
} from './api'
import type { CategoryView, QuestionStatus } from './api'

/** M5 category repository (04 §9), laid out from `question-categories.html`. */

const router = useRouter()

const categories = ref<CategoryView[]>([])
const questionTotal = ref(0)
const loading = ref(true)
const errorMessage = ref('')
const keyword = ref('')
const statusFilter = ref<'' | QuestionStatus>('')
const page = ref(1)
const size = ref(10)

const drawerVisible = ref(false)
const saving = ref(false)
const drawerError = ref('')
const editingId = ref<string | null>(null)
const form = ref({ name: '', sortOrder: 1 })
const orderingId = ref<string | null>(null)
const confirmTarget = ref<CategoryView | null>(null)
const toggling = ref(false)

const activeCount = computed(
  () => categories.value.filter((category) => category.status === 'active').length,
)
const inactiveCount = computed(() => categories.value.length - activeCount.value)
const filtered = computed(() => {
  const text = keyword.value.trim().toLowerCase()
  return categories.value
    .filter((category) => !statusFilter.value || category.status === statusFilter.value)
    .filter((category) => !text || category.name.toLowerCase().includes(text))
})
const paged = computed(() => {
  const start = (page.value - 1) * size.value
  return filtered.value.slice(start, start + size.value)
})

function errorText(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

function shortDate(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleDateString('zh-CN')
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const [list, questions] = await Promise.all([
      listCategories(),
      listQuestions({ page: 1, size: 1 }).catch(() => ({ total: 0 })),
    ])
    categories.value = list
    questionTotal.value = questions.total
    if (page.value > 1 && paged.value.length === 0) {
      page.value = 1
    }
  } catch (error) {
    errorMessage.value = errorText(error, '类别加载失败，请重试。')
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
}

function openCreate(): void {
  editingId.value = null
  drawerError.value = ''
  form.value = {
    name: '',
    sortOrder:
      categories.value.reduce((max, category) => Math.max(max, category.sort_order), 0) + 1,
  }
  drawerVisible.value = true
}

function openEdit(category: CategoryView): void {
  editingId.value = category.category_id
  drawerError.value = ''
  form.value = { name: category.name, sortOrder: category.sort_order }
  drawerVisible.value = true
}

async function save(): Promise<void> {
  if (!form.value.name.trim()) {
    drawerError.value = '类别名称必填，且不超过 50 字。'
    return
  }
  saving.value = true
  drawerError.value = ''
  try {
    if (editingId.value) {
      await updateCategory(editingId.value, {
        name: form.value.name.trim(),
        sort_order: form.value.sortOrder,
      })
      ElMessage.success('类别已更新')
    } else {
      await createCategory({
        name: form.value.name.trim(),
        sort_order: form.value.sortOrder,
      })
      ElMessage.success('类别已创建')
    }
    drawerVisible.value = false
    await load()
  } catch (error) {
    drawerError.value = errorText(error, '保存失败。')
  } finally {
    saving.value = false
  }
}

async function move(category: CategoryView, direction: -1 | 1): Promise<void> {
  const ordered = [...categories.value].sort(
    (left, right) =>
      left.sort_order - right.sort_order || left.name.localeCompare(right.name, 'zh-CN'),
  )
  const index = ordered.findIndex((item) => item.category_id === category.category_id)
  const target = ordered[index + direction]
  if (index < 0 || !target) {
    return
  }
  orderingId.value = category.category_id
  errorMessage.value = ''
  try {
    const currentSort = index + 1
    const targetSort = index + direction + 1
    await updateCategory(category.category_id, { sort_order: targetSort })
    await updateCategory(target.category_id, { sort_order: currentSort })
    await load()
  } catch (error) {
    errorMessage.value = errorText(error, '排序更新失败。')
  } finally {
    orderingId.value = null
  }
}

function requestToggle(category: CategoryView): void {
  if (category.status === 'active') {
    confirmTarget.value = category
    return
  }
  void performToggle(category)
}

async function performToggle(category: CategoryView): Promise<void> {
  const next: QuestionStatus = category.status === 'active' ? 'inactive' : 'active'
  toggling.value = true
  try {
    await updateCategory(category.category_id, { status: next })
    ElMessage.success(next === 'active' ? '类别已启用' : '类别已停用')
    confirmTarget.value = null
    await load()
  } catch (error) {
    errorMessage.value = errorText(error, '状态更新失败。')
  } finally {
    toggling.value = false
  }
}

function back(): void {
  void router.push('/teacher/question-bank')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">CATEGORY / 类别管理</p>
        <h1 class="page-title">类别管理</h1>
        <p class="page-lead">本校题库的类别仓库。类别用于题目筛选与任务选题；停用类别不会删除历史题目。</p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="back">
          <AppIcon name="arrow-left" />返回题库
        </button>
        <button type="button" class="btn btn--primary" @click="openCreate">
          <AppIcon name="plus" />新增类别
        </button>
      </div>
    </header>

    <div class="stat-strip category-stat-strip">
      <div class="stat">
        <div class="stat__label">类别</div>
        <div class="stat__value">{{ categories.length }}</div>
        <div class="stat__meta">本校题库</div>
      </div>
      <div class="stat">
        <div class="stat__label">启用</div>
        <div class="stat__value category-stat-active">{{ activeCount }}</div>
        <div class="stat__meta">可用于选题</div>
      </div>
      <div class="stat">
        <div class="stat__label">停用</div>
        <div class="stat__value">{{ inactiveCount }}</div>
        <div class="stat__meta">保留历史引用</div>
      </div>
      <div class="stat">
        <div class="stat__label">题目</div>
        <div class="stat__value stat__value--brand">{{ questionTotal }}</div>
        <div class="stat__meta">全部类别合计</div>
      </div>
    </div>

    <ErrorState
      v-if="errorMessage"
      title="类别加载失败"
      :message="errorMessage"
      @retry="load"
    />

    <div v-else class="category-layout">
      <div class="category-main">
        <div class="card">
          <div class="category-toolbar">
            <label class="input-affix category-search">
              <AppIcon name="search" />
              <input v-model="keyword" class="input" type="search" placeholder="搜索类别名称" aria-label="搜索类别" @input="search">
            </label>
            <select v-model="statusFilter" class="select" aria-label="类别状态" @change="search">
              <option value="">全部状态</option>
              <option value="active">启用</option>
              <option value="inactive">停用</option>
            </select>
            <span class="category-toolbar__spacer"></span>
            <span class="field-hint">按排序值升序 · 共 {{ filtered.length }} 个类别</span>
          </div>

          <LoadingState v-if="loading" text="正在加载类别…" inline />
          <EmptyState v-else-if="filtered.length === 0" description="没有匹配的类别" icon="layers" />
          <template v-else>
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr>
                    <th>类别</th>
                    <th class="num">排序</th>
                    <th>状态</th>
                    <th>更新时间</th>
                    <th class="actions">操作</th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="category in paged"
                    :key="category.category_id"
                    :class="{ 'row-muted': category.status !== 'active' }"
                  >
                    <td>
                      <div class="category-name">
                        <span class="category-name__mark">{{ category.name.slice(0, 1) }}</span>
                        <div>
                          <strong>{{ category.name }}</strong>
                          <span>类别 ID {{ category.category_id.slice(0, 8) }}</span>
                        </div>
                      </div>
                    </td>
                    <td class="num">
                      <div class="sort-cell">
                        <span>{{ category.sort_order }}</span>
                        <button
                          type="button"
                          class="btn btn--ghost btn--xs"
                          :disabled="orderingId !== null"
                          @click="move(category, -1)"
                        >
                          上移
                        </button>
                        <button
                          type="button"
                          class="btn btn--ghost btn--xs"
                          :disabled="orderingId !== null"
                          @click="move(category, 1)"
                        >
                          下移
                        </button>
                      </div>
                    </td>
                    <td>
                      <span :class="category.status === 'active' ? 'badge badge--success' : 'badge'">
                        {{ category.status === 'active' ? '启用' : '停用' }}
                      </span>
                    </td>
                    <td class="xs faint">{{ shortDate(category.updated_at) }}</td>
                    <td class="actions">
                      <button type="button" class="btn btn--secondary btn--xs" @click="openEdit(category)">编辑</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="requestToggle(category)">
                        {{ category.status === 'active' ? '停用' : '启用' }}
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">
                共 {{ filtered.length }} 个类别 · 显示 {{ filtered.length === 0 ? 0 : (page - 1) * size + 1 }}—{{ Math.min(page * size, filtered.length) }}
              </span>
              <AppPagination
                v-model:page="page"
                :page-size="size"
                :total="filtered.length"
                label="类别分页"
              />
            </div>
          </template>
        </div>
      </div>

      <aside class="aside-card">
        <div class="card-head">
          <div class="card-head__main">
            <h2 class="card-title">类别说明</h2>
            <p class="card-sub">题库仓库规则</p>
          </div>
        </div>
        <div class="card-body">
          <div class="note-list">
            <span>· 类别排序值决定题库筛选与选题抽屉的显示顺序。</span>
            <span>· 停用类别不会删除历史题目，也不能在新任务中被选题。</span>
            <span>· 每道题必须属于一个类别；类别名称在本校题库内唯一。</span>
            <span>· 类别列表使用分页；题目引用使用搜索 + 分页列表。</span>
          </div>
          <button type="button" class="btn btn--secondary btn--block btn--sm aside-back" @click="back">
            返回题目列表
          </button>
        </div>
      </aside>
    </div>

    <AppDrawer
      v-model="drawerVisible"
      :title="editingId ? '编辑类别' : '新增类别'"
      subtitle="本校题库 · 类别名称唯一"
    >
      <div v-if="drawerError" class="alert alert--danger drawer-alert" role="alert">
        <AppIcon name="alert-triangle" />
        <div><span>{{ drawerError }}</span></div>
      </div>
      <label class="field">
        <span class="label">类别名称 <span class="req">*</span></span>
        <input v-model="form.name" class="input" maxlength="50" placeholder="例如：班级管理">
      </label>
      <label class="field drawer-field">
        <span class="label">排序值</span>
        <input v-model.number="form.sortOrder" class="input" type="number" min="1" aria-label="排序值">
        <span class="field-hint">数值越小越靠前；建议按 10 递增。</span>
      </label>
      <div class="alert alert--info drawer-field">
        <AppIcon name="info" />
        <div><span>停用类别不会影响已发布任务中的题目快照。</span></div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="drawerVisible = false">取消</button>
        <button type="button" class="btn btn--primary" :disabled="saving" @click="save">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </template>
    </AppDrawer>

    <AppModal
      :model-value="confirmTarget !== null"
      title="停用类别"
      subtitle="停用后 M3 新任务选题不再展示该类别下的题目。"
      @update:model-value="confirmTarget = null"
    >
      <div class="alert alert--info">
        <AppIcon name="info" />
        <div>
          类别「<strong>{{ confirmTarget?.name }}</strong>」停用后，已发布任务中的题目快照不受影响；类别下仍有题目时不能删除。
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

<style scoped src="../../styles/pages/question-categories.css"></style>

<style scoped>
.category-stat-strip {
  margin-bottom: 22px;
}

.category-stat-active {
  color: var(--success);
}

.category-search {
  flex: 1;
}

.category-search .input {
  max-width: 280px;
}

.sort-cell {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  color: var(--text-2);
  font-family: var(--font-mono);
  font-size: 10px;
}

.sort-cell .btn {
  font-family: var(--font-sans);
}

.aside-back {
  margin-top: 12px;
}

.drawer-field {
  margin-top: 14px;
}

.drawer-alert {
  margin-bottom: 14px;
}
</style>
