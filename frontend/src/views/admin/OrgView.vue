<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  apiMessage,
  createClass,
  createMajor,
  currentSchool,
  downloadImportTemplate,
  importClasses,
  importErrorRows,
  importMajors,
  listAdminClasses,
  listAdminMajors,
  updateClass,
  updateMajor,
} from '../../api/auth'
import type { ClassView, ImportErrorRow, MajorView, SchoolView } from '../../api/auth'
import AppIcon from '../../components/common/AppIcon.vue'
import AppModal from '../../components/common/AppModal.vue'
import AppPagination from '../../components/common/AppPagination.vue'
import EmptyState from '../../components/common/EmptyState.vue'

/**
 * 学校与组织（FR-M1-04 / 03 §3.9 /admin/org）：
 * 专业 / 班级维护，停用不删除；新增与编辑均在独立弹窗完成，
 * 列表提供分页与空态，导入失败按行展示。
 */

const school = ref<SchoolView | null>(null)
const majors = ref<MajorView[]>([])
const classes = ref<ClassView[]>([])
const selectedMajor = ref<string>('')

const majorPage = ref(1)
const classPage = ref(1)
const pageSize = 8
const pagedMajors = computed(() =>
  majors.value.slice((majorPage.value - 1) * pageSize, majorPage.value * pageSize),
)
const pagedClasses = computed(() =>
  classes.value.slice((classPage.value - 1) * pageSize, classPage.value * pageSize),
)

const activeMajorCount = computed(() => majors.value.filter((major) => major.active).length)
const activeClassCount = computed(() => classes.value.filter((item) => item.active).length)
const inactiveMajorCount = computed(() => majors.value.length - activeMajorCount.value)

const majorDialogVisible = ref(false)
const majorDialogTitle = ref('新增专业')
const editingMajorId = ref<string | null>(null)
const majorForm = reactive({ name: '', active: true })

const classDialogVisible = ref(false)
const classDialogTitle = ref('新增班级')
const editingClassId = ref<string | null>(null)
const classForm = reactive({ majorId: '', grade: '', name: '', active: true })

const importErrors = ref<ImportErrorRow[]>([])
const importErrorVisible = ref(false)
const importErrorTitle = ref('')
const lastImport = ref<{ type: 'major' | 'class'; total: number; created: number; updated: number } | null>(null)

const majorFileInput = ref<HTMLInputElement | null>(null)
const classFileInput = ref<HTMLInputElement | null>(null)
const importMenuVisible = ref(false)

async function reload(): Promise<void> {
  school.value = await currentSchool().catch(() => null)
  majors.value = await listAdminMajors().catch(() => [])
  classes.value = await listAdminClasses(selectedMajor.value || undefined).catch(() => [])
  majorPage.value = 1
  classPage.value = 1
}

function openMajorDialog(major?: MajorView): void {
  editingMajorId.value = major?.id ?? null
  majorDialogTitle.value = major ? '编辑专业' : '新增专业'
  majorForm.name = major?.name ?? ''
  majorForm.active = major?.active ?? true
  majorDialogVisible.value = true
}

async function saveMajor(): Promise<void> {
  if (!majorForm.name.trim()) {
    ElMessage.warning('请输入专业名称')
    return
  }
  try {
    if (editingMajorId.value) {
      await updateMajor(editingMajorId.value, {
        name: majorForm.name.trim(),
        active: majorForm.active,
      })
      ElMessage.success('专业已更新')
    } else {
      await createMajor(majorForm.name.trim())
      ElMessage.success('专业已创建')
    }
    majorDialogVisible.value = false
    await reload()
  } catch (error) {
    ElMessage.error(apiMessage(error, '保存失败'))
  }
}

async function toggleMajor(major: MajorView): Promise<void> {
  try {
    await updateMajor(major.id, { active: !major.active })
    ElMessage.success(major.active ? '专业已停用' : '专业已启用')
    await reload()
  } catch (error) {
    ElMessage.error(apiMessage(error, '操作失败'))
  }
}

function openClassDialog(item?: ClassView): void {
  editingClassId.value = item?.id ?? null
  classDialogTitle.value = item ? '编辑班级' : '新增班级'
  classForm.majorId = item?.major_id ?? selectedMajor.value ?? ''
  classForm.grade = item?.grade ?? ''
  classForm.name = item?.name ?? ''
  classForm.active = item?.active ?? true
  classDialogVisible.value = true
}

async function saveClass(): Promise<void> {
  if (!classForm.majorId || !classForm.grade.trim() || !classForm.name.trim()) {
    ElMessage.warning('请填写专业、年级与班名')
    return
  }
  try {
    if (editingClassId.value) {
      await updateClass(editingClassId.value, {
        majorId: classForm.majorId,
        grade: classForm.grade.trim(),
        name: classForm.name.trim(),
        active: classForm.active,
      })
      ElMessage.success('班级已更新')
    } else {
      await createClass(classForm.majorId, classForm.grade.trim(), classForm.name.trim())
      ElMessage.success('班级已创建')
    }
    classDialogVisible.value = false
    await reload()
  } catch (error) {
    ElMessage.error(apiMessage(error, '保存失败'))
  }
}

async function filterByMajor(): Promise<void> {
  classPage.value = 1
  classes.value = await listAdminClasses(selectedMajor.value || undefined)
}

async function handleImport(type: 'major' | 'class', file: File): Promise<void> {
  try {
    const result =
      type === 'major'
        ? await importMajors(file)
        : await importClasses(file)
    lastImport.value = {
      type,
      total: result.total,
      created: result.created,
      updated: result.updated,
    }
    ElMessage.success(
      `导入完成：共 ${result.total} 行，新增 ${result.created}，更新 ${result.updated}`,
    )
    importErrors.value = []
    await reload()
  } catch (error) {
    const rows = importErrorRows(error)
    if (rows.length > 0) {
      importErrors.value = rows
      importErrorTitle.value = type === 'major' ? '专业导入失败' : '班级导入失败'
      importErrorVisible.value = true
    }
    ElMessage.error(apiMessage(error, '导入失败，整批未写入'))
  }
}

function onMajorFile(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) {
    void handleImport('major', file)
  }
}

function onClassFile(event: Event): void {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) {
    void handleImport('class', file)
  }
}

function openImportMenu(): void {
  importMenuVisible.value = true
}

function triggerMajorImport(): void {
  importMenuVisible.value = false
  majorFileInput.value?.click()
}

function triggerClassImport(): void {
  importMenuVisible.value = false
  classFileInput.value?.click()
}

async function downloadTemplate(type: 'major' | 'class'): Promise<void> {
  try {
    await downloadImportTemplate(type)
  } catch {
    ElMessage.error('模板下载失败')
  }
}

onMounted(reload)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">ORGANIZATION / 学校与组织</p>
        <h1 class="page-title">学校与组织</h1>
        <p class="page-lead">
          当前学校：{{ school?.name ?? '未创建' }}。专业与班级停用后不再出现在注册选项，已有学生关系保留。
        </p>
      </div>
      <div class="head-actions">
        <button type="button" class="btn btn--secondary" @click="downloadTemplate('major')">
          <AppIcon name="download" />下载模板
        </button>
        <button type="button" class="btn btn--primary" @click="openImportMenu">
          <AppIcon name="upload" />导入组织
        </button>
      </div>
    </header>

    <div class="stat-strip org-stat-strip">
      <div class="stat">
        <div class="stat__label">专业</div>
        <div class="stat__value">{{ majors.length }}</div>
        <div class="stat__meta">启用 {{ activeMajorCount }} · 停用 {{ inactiveMajorCount }}</div>
      </div>
      <div class="stat">
        <div class="stat__label">班级</div>
        <div class="stat__value">{{ classes.length }}</div>
        <div class="stat__meta">启用 {{ activeClassCount }}</div>
      </div>
      <div class="stat">
        <div class="stat__label">专业筛选</div>
        <div class="stat__value">{{ selectedMajor ? 1 : majors.length }}</div>
        <div class="stat__meta">{{ selectedMajor ? '当前查看单个专业' : '全部专业' }}</div>
      </div>
      <div class="stat">
        <div class="stat__label">最近导入</div>
        <div class="stat__value">{{ lastImport ? lastImport.total : '—' }}</div>
        <div class="stat__meta">{{ lastImport ? (lastImport.type === 'major' ? '专业导入' : '班级导入') : '暂无本次导入' }}</div>
      </div>
    </div>

    <div class="org-layout">
      <div class="org-main">
        <section class="org-card">
          <div class="org-card__head">
            <div>
              <h2>专业</h2>
              <p>停用后不再出现在注册选项；已有课程/教师关系保留。</p>
            </div>
            <div class="org-card__actions">
              <button type="button" class="btn btn--ghost btn--sm" @click="downloadTemplate('major')">下载模板</button>
              <button type="button" class="btn btn--secondary btn--sm" @click="triggerMajorImport">
                <AppIcon name="upload" />导入
              </button>
              <button type="button" class="btn btn--primary btn--sm" @click="openMajorDialog()">
                <AppIcon name="plus" />新增专业
              </button>
            </div>
          </div>
          <EmptyState v-if="majors.length === 0" description="暂无专业，点击「新增专业」创建" icon="book" />
          <template v-else>
            <div class="table-wrap">
              <table class="table table--compact">
                <thead>
                  <tr><th>专业</th><th>状态</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="major in pagedMajors" :key="major.id" :class="{ 'row-muted': !major.active }">
                    <td>
                      <div class="org-name">
                        <span class="org-name__mark">{{ major.name.slice(0, 1) }}</span>
                        <strong>{{ major.name }}</strong>
                      </div>
                    </td>
                    <td>
                      <span class="badge" :class="major.active ? 'badge--success' : ''">
                        {{ major.active ? '启用' : '停用' }}
                      </span>
                    </td>
                    <td class="actions">
                      <button type="button" class="btn btn--ghost btn--xs" @click="openMajorDialog(major)">编辑</button>
                      <button type="button" class="btn btn--ghost btn--xs" @click="toggleMajor(major)">
                        {{ major.active ? '停用' : '启用' }}
                      </button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ majors.length }} 个专业 · 显示 {{ pagedMajors.length }}</span>
              <AppPagination v-model:page="majorPage" :page-size="pageSize" :total="majors.length" label="专业分页" />
            </div>
          </template>
        </section>

        <section class="org-card">
          <div class="org-card__head">
            <div>
              <h2>班级</h2>
              <p>班级必须属于专业与年级；学生注册时按学校 / 专业 / 年级匹配。</p>
            </div>
            <div class="org-card__actions">
              <button type="button" class="btn btn--ghost btn--sm" @click="downloadTemplate('class')">下载模板</button>
              <button type="button" class="btn btn--secondary btn--sm" @click="triggerClassImport">
                <AppIcon name="upload" />导入
              </button>
              <button type="button" class="btn btn--primary btn--sm" @click="openClassDialog()">
                <AppIcon name="plus" />新增班级
              </button>
            </div>
          </div>
          <div class="org-filter">
            <select v-model="selectedMajor" class="select" aria-label="按专业筛选班级" @change="filterByMajor">
              <option value="">全部专业</option>
              <option v-for="major in majors" :key="major.id" :value="major.id">{{ major.name }}</option>
            </select>
          </div>
          <EmptyState v-if="classes.length === 0" description="暂无班级，点击「新增班级」创建" icon="grid" />
          <template v-else>
            <div class="table-wrap">
              <table class="table table--compact">
                <thead>
                  <tr><th>班级</th><th>专业</th><th class="num">年级</th><th>状态</th><th class="actions">操作</th></tr>
                </thead>
                <tbody>
                  <tr v-for="item in pagedClasses" :key="item.id" :class="{ 'row-muted': !item.active }">
                    <td class="strong">{{ item.name }}</td>
                    <td>{{ item.major_name ?? '—' }}</td>
                    <td class="num">{{ item.grade }}</td>
                    <td>
                      <span class="badge" :class="item.active ? 'badge--success' : ''">
                        {{ item.active ? '启用' : '停用' }}
                      </span>
                    </td>
                    <td class="actions">
                      <button type="button" class="btn btn--ghost btn--xs" @click="openClassDialog(item)">编辑</button>
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
            <div class="list-foot">
              <span class="list-foot__info">共 {{ classes.length }} 个班级 · 显示 {{ pagedClasses.length }}</span>
              <AppPagination v-model:page="classPage" :page-size="pageSize" :total="classes.length" label="班级分页" />
            </div>
          </template>
        </section>
      </div>

      <aside class="side-stack">
        <section class="side-card">
          <div class="school-mark">
            <span class="school-mark__seal">{{ (school?.name ?? '学校').slice(0, 2) }}</span>
            <div class="school-mark__main">
              <strong>{{ school?.name ?? '未创建学校' }}</strong>
              <span>管理员账号 · 学校组织数据</span>
            </div>
          </div>
          <dl class="school-meta">
            <div class="school-meta__row"><dt>学校 ID</dt><dd class="mono">{{ school?.school_id ?? '—' }}</dd></div>
            <div class="school-meta__row"><dt>专业</dt><dd>{{ majors.length }} 个</dd></div>
            <div class="school-meta__row"><dt>班级</dt><dd>{{ classes.length }} 个</dd></div>
            <div class="school-meta__row"><dt>启用专业</dt><dd>{{ activeMajorCount }} 个</dd></div>
          </dl>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">导入组织</h2>
              <p class="card-sub">CSV / XLSX · 整批校验</p>
            </div>
          </div>
          <div class="import-zone" @click="openImportMenu">
            <AppIcon name="upload" />
            <strong>选择导入类型</strong>
            <span>专业 / 班级 · CSV / Excel，≤ 10 MB</span>
          </div>
          <div class="import-history">
            <div v-if="lastImport" class="import-item">
              <AppIcon name="check-circle" />
              <div class="import-item__main">
                <strong>{{ lastImport.type === 'major' ? '专业导入' : '班级导入' }}</strong>
                <span>共 {{ lastImport.total }} 条 · 新增 {{ lastImport.created }} · 更新 {{ lastImport.updated }}</span>
              </div>
            </div>
            <div v-else class="import-item">
              <AppIcon name="info" />
              <div class="import-item__main">
                <strong>尚未导入</strong>
                <span>选择文件后在这里显示本次结果</span>
              </div>
            </div>
            <div class="import-actions">
              <button type="button" class="btn btn--ghost btn--xs" @click="triggerMajorImport">导入专业</button>
              <button type="button" class="btn btn--ghost btn--xs" @click="triggerClassImport">导入班级</button>
            </div>
            <button
              v-if="importErrors.length > 0"
              type="button"
              class="btn btn--ghost btn--sm btn--block"
              @click="importErrorVisible = true"
            >
              查看上次导入错误
            </button>
          </div>
        </section>

        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main">
              <h2 class="card-title">操作提示</h2>
            </div>
          </div>
          <div class="card-body">
            <div class="org-tips">
              <span>· 停用专业 / 班级不会删除历史关系。</span>
              <span>· 导入整批校验，任意一行失败则整批不写入。</span>
              <span>· 只维护组织数据；管理员不参与任务与评测。</span>
            </div>
          </div>
        </section>
      </aside>
    </div>

    <input ref="majorFileInput" type="file" accept=".csv,.xlsx,.xls" hidden @change="onMajorFile">
    <input ref="classFileInput" type="file" accept=".csv,.xlsx,.xls" hidden @change="onClassFile">

    <AppModal v-model="importMenuVisible" title="导入组织" subtitle="选择导入专业或班级，整批校验">
      <div class="import-menu">
        <button type="button" class="import-menu__item" @click="triggerMajorImport">
          <AppIcon name="book" />
          <strong>导入专业</strong>
          <span>使用专业模板，上传 CSV / Excel</span>
        </button>
        <button type="button" class="import-menu__item" @click="triggerClassImport">
          <AppIcon name="grid" />
          <strong>导入班级</strong>
          <span>使用班级模板，上传 CSV / Excel</span>
        </button>
      </div>
    </AppModal>

    <AppModal v-model="majorDialogVisible" :title="majorDialogTitle" subtitle="专业名称在本校范围内唯一">
      <div class="form-grid">
        <label class="field span-2">
          <span class="label">专业名称 <span class="req">*</span></span>
          <input v-model="majorForm.name" class="input" maxlength="100" placeholder="例如：汉语言文学（师范）">
        </label>
        <label class="field span-2">
          <span class="label">状态</span>
          <select v-model="majorForm.active" class="select">
            <option :value="true">启用</option>
            <option :value="false">停用</option>
          </select>
        </label>
      </div>
      <div class="alert alert--info org-modal-alert">
        <AppIcon name="info" />
        <div>停用专业后，它不再出现在注册选项；已有学生、课程与教师关系保留。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="majorDialogVisible = false">取消</button>
        <button type="button" class="btn btn--primary" @click="saveMajor">
          <AppIcon name="check" />保存专业
        </button>
      </template>
    </AppModal>

    <AppModal v-model="classDialogVisible" :title="classDialogTitle" subtitle="班级必须属于启用中的专业与年级">
      <div class="form-grid">
        <label class="field span-2">
          <span class="label">班级名称 <span class="req">*</span></span>
          <input v-model="classForm.name" class="input" maxlength="100" placeholder="例如：语文2401">
        </label>
        <label class="field span-2">
          <span class="label">所属专业 <span class="req">*</span></span>
          <select v-model="classForm.majorId" class="select">
            <option value="">请选择专业</option>
            <option
              v-for="major in majors.filter((item) => item.active || item.id === classForm.majorId)"
              :key="major.id"
              :value="major.id"
            >
              {{ major.name }}
            </option>
          </select>
        </label>
        <label class="field">
          <span class="label">年级 <span class="req">*</span></span>
          <input v-model="classForm.grade" class="input" placeholder="例如：2024">
        </label>
        <label class="field">
          <span class="label">状态</span>
          <select v-model="classForm.active" class="select">
            <option :value="true">启用</option>
            <option :value="false">停用</option>
          </select>
        </label>
      </div>
      <div class="alert alert--info org-modal-alert">
        <AppIcon name="info" />
        <div>班级停用后不再出现在注册与选课匹配中；已有学生关系保留。</div>
      </div>
      <template #footer>
        <button type="button" class="btn btn--secondary" @click="classDialogVisible = false">取消</button>
        <button type="button" class="btn btn--primary" @click="saveClass">
          <AppIcon name="check" />保存班级
        </button>
      </template>
    </AppModal>

    <AppModal v-model="importErrorVisible" :title="importErrorTitle" subtitle="整批未写入 · 修正后重新上传">
      <div class="table-wrap">
        <table class="table table--compact">
          <thead><tr><th>行号</th><th>列</th><th>问题</th></tr></thead>
          <tbody>
            <tr v-for="(row, index) in importErrors" :key="`${row.row}-${index}`">
              <td class="mono">{{ row.row }}</td>
              <td>{{ row.column }}</td>
              <td>{{ row.message }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <template #footer>
        <button type="button" class="btn btn--primary" @click="importErrorVisible = false">关闭</button>
      </template>
    </AppModal>
  </div>
</template>

<style scoped src="../../styles/pages/admin-org.css"></style>

<style scoped>
.org-stat-strip {
  margin-bottom: 22px;
}

.org-filter {
  padding: 12px 18px 0;
}

.org-filter .select {
  width: 200px;
}

.org-modal-alert {
  margin-top: 14px;
}

.org-tips {
  display: grid;
  gap: 7px;
  color: var(--text-3);
  font-size: 9.5px;
  line-height: 1.6;
}

.import-actions {
  display: flex;
  gap: 4px;
  margin-top: 8px;
}

.import-menu {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.import-menu__item {
  display: grid;
  justify-items: start;
  gap: 5px;
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: var(--r-md);
  background: var(--surface);
  color: var(--text);
  text-align: left;
}

.import-menu__item:hover {
  border-color: var(--brand);
  background: var(--brand-wash);
}

.import-menu__item [data-icon] > svg {
  width: 18px;
  height: 18px;
  color: var(--brand);
}

.import-menu__item strong {
  font-size: 12px;
}

.import-menu__item span {
  color: var(--text-3);
  font-size: 9.5px;
}
</style>
