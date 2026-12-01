<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listAdminMajors,
  listTeachers,
  updateTeacherAdminRole,
  updateTeacherMajors,
} from '../../api/auth'
import type { MajorView, TeacherRow } from '../../api/auth'
import AppIcon from '../../components/common/AppIcon.vue'
import AppDrawer from '../../components/common/AppDrawer.vue'
import EmptyState from '../../components/common/EmptyState.vue'

/**
 * 教师管理（FR-M1-08 / FR-M1-12 / 03 §3.9 /admin/teachers）：
 * 教师搜索、专业范围抽屉（搜索栏 + 可滚动列表 + 已选计数 / 清空）、
 * 权限管理（角色开关 + 生效说明）。管理员只叠加 admin，主身份仍是教师。
 */

const teachers = ref<TeacherRow[]>([])
const majors = ref<MajorView[]>([])
const teacherSearch = ref('')
const majorFilter = ref('')
const roleFilter = ref<'' | 'admin' | 'teacher'>('')

const filteredTeachers = computed(() => {
  const keyword = teacherSearch.value.trim().toLowerCase()
  return teachers.value.filter((teacher) => {
    if (keyword) {
      const matchesName = teacher.username.toLowerCase().includes(keyword)
      const matchesMajor = teacher.majors.some((major) => major.name.toLowerCase().includes(keyword))
      if (!matchesName && !matchesMajor) {
        return false
      }
    }
    if (majorFilter.value && !teacher.majors.some((major) => major.id === majorFilter.value)) {
      return false
    }
    if (roleFilter.value === 'admin' && !teacher.roles.includes('admin')) {
      return false
    }
    if (roleFilter.value === 'teacher' && !teacher.roles.includes('teacher')) {
      return false
    }
    return true
  })
})

const adminCount = computed(() => teachers.value.filter((teacher) => teacher.roles.includes('admin')).length)
const incompleteTeachers = computed(() => teachers.value.filter((teacher) => teacher.majors.length === 0))
const coveredMajors = computed(() => {
  const ids = new Set<string>()
  for (const teacher of teachers.value) {
    for (const major of teacher.majors) {
      ids.add(major.id)
    }
  }
  return ids.size
})

const editing = ref<TeacherRow | null>(null)
const selected = ref<string[]>([])
const majorSearch = ref('')
const drawerOpen = ref(false)
const permissionForm = reactive({ admin: false })
const saving = ref(false)

const filteredMajors = computed(() => {
  const keyword = majorSearch.value.trim().toLowerCase()
  return majors.value.filter(
    (major) => !keyword || major.name.toLowerCase().includes(keyword),
  )
})

async function reload(): Promise<void> {
  teachers.value = await listTeachers().catch(() => [])
  majors.value = await listAdminMajors().catch(() => [])
}

function startEdit(row: TeacherRow): void {
  editing.value = row
  selected.value = row.majors.map((item) => item.id)
  majorSearch.value = ''
  permissionForm.admin = row.roles.includes('admin')
  drawerOpen.value = true
}

function closeDrawer(): void {
  drawerOpen.value = false
  editing.value = null
}

function toggleMajor(id: string): void {
  const index = selected.value.indexOf(id)
  if (index >= 0) {
    selected.value.splice(index, 1)
  } else {
    selected.value.push(id)
  }
}

function clearSelected(): void {
  selected.value = []
}

async function save(): Promise<void> {
  if (!editing.value) {
    return
  }
  if (selected.value.length === 0) {
    ElMessage.warning('每位教师至少保留一个有效专业')
    return
  }
  saving.value = true
  try {
    const adminChanged =
      permissionForm.admin !== editing.value.roles.includes('admin')
    await updateTeacherMajors(editing.value.account_id, selected.value)
    if (adminChanged) {
      await updateTeacherAdminRole(editing.value.account_id, permissionForm.admin)
      ElMessage.success(
        permissionForm.admin
          ? '专业范围已更新；管理员权限已授予，重新登录后生效'
          : '专业范围已更新；管理员权限已撤销，重新登录后生效',
      )
    } else {
      ElMessage.success('专业范围已更新，旧关系保留为历史')
    }
    closeDrawer()
    await reload()
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '更新失败')
  } finally {
    saving.value = false
  }
}

function avatarTone(index: number): string {
  return ['avatar--gold', 'avatar--cinnabar', 'avatar--blue', 'avatar--ink'][index % 4]
}

onMounted(reload)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">TEACHERS / 教师管理</p>
        <h1 class="page-title">教师管理</h1>
        <p class="page-lead">维护教师专业范围与附加角色。教师兼管理员时，权限取并集；主身份仍为教师。</p>
      </div>
      <div class="head-actions">
        <router-link to="/admin/org" class="btn btn--secondary">
          <AppIcon name="layers" />去维护组织
        </router-link>
      </div>
    </header>

    <div class="stat-strip teachers-stat-strip">
      <div class="stat">
        <div class="stat__label">教师</div>
        <div class="stat__value">{{ teachers.length }}</div>
        <div class="stat__meta">含 {{ adminCount }} 名管理员</div>
      </div>
      <div class="stat">
        <div class="stat__label">管理员</div>
        <div class="stat__value stat__value--accent">{{ adminCount }}</div>
        <div class="stat__meta">教师兼管理员</div>
      </div>
      <div class="stat">
        <div class="stat__label">待完善专业</div>
        <div class="stat__value">{{ incompleteTeachers.length }}</div>
        <div class="stat__meta">未绑定启用专业</div>
      </div>
      <div class="stat">
        <div class="stat__label">覆盖专业</div>
        <div class="stat__value">{{ coveredMajors }}</div>
        <div class="stat__meta">教师已绑定专业</div>
      </div>
    </div>

    <div class="teachers-layout">
      <div>
        <div class="grading-toolbar teacher-filters">
          <label class="input-affix teacher-search">
            <AppIcon name="search" />
            <input
              v-model="teacherSearch"
              class="input"
              type="search"
              placeholder="搜索教师姓名 / 用户名"
              aria-label="搜索教师"
            >
          </label>
          <select v-model="majorFilter" class="select teacher-filter-select" aria-label="专业筛选">
            <option value="">全部专业</option>
            <option v-for="major in majors" :key="major.id" :value="major.id">{{ major.name }}</option>
          </select>
          <select v-model="roleFilter" class="select teacher-filter-select" aria-label="角色筛选">
            <option value="">全部角色</option>
            <option value="teacher">教师</option>
            <option value="admin">管理员</option>
          </select>
          <span class="teacher-filter-spacer"></span>
          <span class="field-hint">共 {{ filteredTeachers.length }} 人</span>
        </div>

        <div class="card">
          <EmptyState v-if="filteredTeachers.length === 0" description="未找到教师" icon="users" />
          <template v-else>
            <div class="table-wrap">
              <table class="table">
                <thead>
                  <tr><th>教师</th><th>账号</th><th>专业范围</th><th>角色</th><th>状态</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="(teacher, index) in filteredTeachers" :key="teacher.account_id">
                    <td>
                      <div class="teacher-cell">
                        <span class="avatar avatar--sm" :class="avatarTone(index)">{{ teacher.username.slice(0, 1) }}</span>
                        <div class="teacher-cell__main">
                          <strong>{{ teacher.username }}</strong>
                          <span>{{ teacher.majors.length }} 个专业范围</span>
                        </div>
                      </div>
                    </td>
                    <td class="mono xs">{{ teacher.account_id.slice(0, 8) }}</td>
                    <td>
                      <div v-if="teacher.majors.length" class="major-tags">
                        <span v-for="major in teacher.majors" :key="major.id" class="major-tag">{{ major.name }}</span>
                      </div>
                      <span v-else class="field-hint">未设置</span>
                    </td>
                    <td>
                      <div class="role-tags">
                        <span class="role-tag role-tag--teacher">教师</span>
                        <span v-if="teacher.roles.includes('admin')" class="role-tag role-tag--admin">管理员</span>
                      </div>
                    </td>
                    <td>
                      <span class="badge" :class="teacher.majors.length ? 'badge--success' : 'badge--warning'">
                        {{ teacher.majors.length ? '启用' : '待完善专业' }}
                      </span>
                    </td>
                    <td class="actions">
                      <button type="button" class="btn btn--secondary btn--xs" @click="startEdit(teacher)">
                        专业 / 权限
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ filteredTeachers.length }} 名教师</span>
              <span class="pagination__info">按姓名筛选</span>
            </div>
          </template>
        </div>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">角色说明</h2>
              <p class="card-sub">教师 / 管理员</p>
            </div>
          </div>
          <div class="card-body">
            <div class="role-note">
              <div class="role-note__item"><AppIcon name="check-circle" /><span>教师可建课、建任务、管理题库、评分与统计。</span></div>
              <div class="role-note__item"><AppIcon name="check-circle" /><span>管理员可维护学校、专业、班级与教师角色，不参与任务与评测。</span></div>
              <div class="role-note__item"><AppIcon name="info" /><span>教师兼管理员时权限取并集，主身份仍为教师；授予 / 撤销管理员需重新登录生效。</span></div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">待完善</h2>
              <p class="card-sub">{{ incompleteTeachers.length }} 名教师</p>
            </div>
          </div>
          <div class="card-body side-tight">
            <div v-if="incompleteTeachers.length === 0" class="field-hint">所有教师都已绑定专业。</div>
            <div v-else class="todo-list">
              <div v-for="teacher in incompleteTeachers.slice(0, 4)" :key="teacher.account_id" class="todo">
                <span class="todo__dot"></span>
                <div><strong>{{ teacher.username }}</strong><span>专业未绑定启用范围</span></div>
              </div>
            </div>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">审核提示</h2>
            </div>
          </div>
          <div class="card-body">
            <p class="field-hint teacher-note">教师专业范围影响课程可见性与建课权限；修改后立即生效。撤销管理员角色不会删除教师身份。</p>
            <router-link to="/admin/org" class="btn btn--secondary btn--block btn--sm teacher-note-link">
              去维护组织
            </router-link>
          </div>
        </section>
      </aside>
    </div>

    <AppDrawer
      v-model="drawerOpen"
      :title="`专业与权限 · ${editing?.username ?? ''}`"
      :subtitle="editing ? `教师 · 账号 ${editing.account_id.slice(0, 8)}` : ''"
      @close="closeDrawer"
    >
      <template v-if="editing">
        <div class="teacher-profile">
          <span class="avatar avatar--lg avatar--gold">{{ editing.username.slice(0, 1) }}</span>
          <div class="teacher-profile__main">
            <strong>{{ editing.username }}</strong>
            <span>{{ editing.majors.map((major) => major.name).join('、') || '未设置专业' }}</span>
          </div>
        </div>

        <div class="teacher-drawer-section">
          <span class="label">专业范围</span>
          <label class="input-affix major-search">
            <AppIcon name="search" />
            <input v-model="majorSearch" class="input" type="search" placeholder="搜索专业名称" aria-label="搜索专业">
          </label>
          <div class="major-selected">
            <span>已选 <strong>{{ selected.length }}</strong> 个专业</span>
            <button type="button" class="btn btn--ghost btn--xs" @click="clearSelected">清空已选</button>
          </div>
          <div v-if="filteredMajors.length === 0" class="major-empty">没有匹配的专业；请调整搜索词。</div>
          <div v-else class="major-list">
            <label
              v-for="major in filteredMajors"
              :key="major.id"
              class="major-check"
              :class="{
                'is-selected': selected.includes(major.id),
                'major-check--disabled': !major.active,
              }"
            >
              <input
                type="checkbox"
                hidden
                :checked="selected.includes(major.id)"
                :disabled="!major.active"
                @change="toggleMajor(major.id)"
              >
              <span class="check-box"><AppIcon name="check" /></span>
              <span>{{ major.name }}</span>
              <span class="major-check__count">{{ major.active ? '' : '已停用' }}</span>
            </label>
          </div>
          <p class="field-hint">至少选择一个启用专业；停用专业不可选，专业停用后需要重新绑定。</p>
        </div>

        <div class="teacher-drawer-section">
          <span class="label">附加角色</span>
          <div class="role-switch">
            <label class="role-option">
              <input type="checkbox" checked hidden disabled>
              <span class="check-box"><AppIcon name="check" /></span>
              <div class="role-option__main"><strong>教师</strong><span>主身份；可建课、任务、题库、评分与统计。</span></div>
            </label>
            <label class="role-option">
              <input v-model="permissionForm.admin" type="checkbox" hidden>
              <span class="check-box"><AppIcon name="check" /></span>
              <div class="role-option__main"><strong>管理员</strong><span>附加角色；可维护学校、组织与教师权限。</span></div>
            </label>
          </div>
        </div>

        <div class="alert alert--warning teacher-drawer-alert">
          <AppIcon name="alert-triangle" />
          <div><span>撤销管理员角色后，该教师将立即失去管理端入口；已创建的组织数据不受影响。</span></div>
        </div>
      </template>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="closeDrawer">取消</button>
        <button type="button" class="btn btn--primary" :disabled="saving" @click="save">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </template>
    </AppDrawer>
  </div>
</template>

<style scoped src="../../styles/pages/admin-teachers.css"></style>

<style scoped>
.teachers-stat-strip {
  margin-bottom: 22px;
}

.teacher-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
}

.teacher-search {
  flex: 1;
  max-width: 280px;
}

.teacher-filter-select {
  width: 150px;
}

.teacher-filter-spacer {
  flex: 1;
}

.side-tight {
  padding-top: 6px;
  padding-bottom: 6px;
}

.teacher-note {
  line-height: 1.7;
}

.teacher-note-link {
  margin-top: 12px;
}

.teacher-drawer-section {
  margin-top: 18px;
}

.teacher-drawer-alert {
  margin-top: 16px;
}

.major-check.is-selected {
  color: var(--text);
}

.major-check .check-box [data-icon] > svg {
  width: 11px;
  height: 11px;
}
</style>
