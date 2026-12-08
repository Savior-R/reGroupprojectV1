<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../../components/common/AppIcon.vue'
import { createSchool, setToken } from '../../api/auth'

/** 首次建校（FR-M1-03 / 03 §3.9 /admin/setup）：建校后服务端返回新 token，替换旧 token。 */

const router = useRouter()
const name = ref('')
const loading = ref(false)

async function submit(): Promise<void> {
  if (!name.value.trim()) {
    ElMessage.warning('请输入学校名称')
    return
  }
  loading.value = true
  try {
    const result = await createSchool(name.value.trim())
    setToken(result.token)
    ElMessage.success(`已创建学校：${result.school.name}`)
    void router.push('/admin')
  } catch (error) {
    ElMessage.error((error as { message?: string }).message ?? '创建失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="page page--narrow setup-page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">FOUNDATION / 创建学校</p>
        <h1 class="page-title">先创建学校，再维护组织。</h1>
        <p class="page-lead">管理员注册后未绑定学校；建校完成后才能维护专业、班级与教师。</p>
      </div>
    </header>

    <div class="setup-layout">
      <form class="card setup-card" @submit.prevent="submit">
        <div class="card-head">
          <div class="card-head__main">
            <h2 class="card-title">创建学校</h2>
            <p class="card-sub">学校名称平台内唯一；创建后自动与当前账号绑定。</p>
          </div>
        </div>
        <div class="card-body">
          <label class="field">
            <span class="label">学校名称 <span class="req">*</span></span>
            <input v-model="name" class="input" maxlength="100" placeholder="例如：华中师范大学">
          </label>
          <div class="alert alert--note setup-note">
            <AppIcon name="info" />
            <div><span>创建后不能创建第二所学校；随后可导入专业与班级，供学生 / 教师注册选择。</span></div>
          </div>
          <button type="submit" class="btn btn--primary setup-submit" :disabled="loading">
            <AppIcon name="check-circle" />{{ loading ? '创建中…' : '创建并绑定' }}
          </button>
        </div>
      </form>

      <aside class="setup-aside">
        <section class="side-card">
          <div class="card-head">
            <div class="card-head__main"><h2 class="card-title">建校后下一步</h2></div>
          </div>
          <div class="card-body">
            <div class="path">
              <div class="path-step is-active"><span class="path-step__mark">1</span><div><strong>创建学校</strong><span>绑定当前管理员账号。</span></div></div>
              <div class="path-step"><span class="path-step__mark">2</span><div><strong>维护专业 / 班级</strong><span>学生注册与课程专业范围依赖。</span></div></div>
              <div class="path-step"><span class="path-step__mark">3</span><div><strong>教师管理</strong><span>授予教师专业范围与附加角色。</span></div></div>
            </div>
          </div>
        </section>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.setup-page {
  padding-top: 40px;
}

.setup-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 20px;
  align-items: start;
  margin-top: 16px;
}

.setup-note {
  margin-top: 16px;
}

.setup-submit {
  margin-top: 18px;
}

.side-card {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
  box-shadow: var(--shadow-1);
}

.side-card .card-head,
.side-card .card-body {
  padding: 16px 18px;
}

.path {
  display: grid;
  gap: 10px;
}

.path-step {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  color: var(--text-2);
  font-size: 10px;
  line-height: 1.55;
}

.path-step__mark {
  display: inline-grid;
  width: 18px;
  height: 18px;
  flex: none;
  place-items: center;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 8px;
}

.path-step.is-active .path-step__mark {
  border-color: var(--brand);
  background: var(--brand);
  color: var(--on-brand);
}

.path-step strong {
  display: block;
  color: var(--text);
  font-size: 10.5px;
  font-weight: 600;
}

.path-step span {
  display: block;
  color: var(--text-3);
}

@media (max-width: 980px) {
  .setup-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
