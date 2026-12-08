<script setup lang="ts">
import { useRouter } from 'vue-router'
import { getToken } from '../../api/auth'
import { decodeJwt, homeFor } from '../../api/jwt'
import AppIcon from '../../components/common/AppIcon.vue'

const router = useRouter()

function goHome(): void {
  const claims = decodeJwt(getToken())
  void router.push(claims ? homeFor(claims) : '/')
}

function goTasks(): void {
  void router.push('/student/tasks')
}
</script>

<template>
  <header class="error-nav">
    <router-link to="/" class="brand" aria-label="三尺讲台">
      <span class="seal seal--sm" aria-hidden="true">三</span>
      <span class="brand__text">
        <span class="brand__name">三尺讲台</span>
        <span class="brand__sub">TEACHING STUDIO</span>
      </span>
    </router-link>
    <div class="error-nav__right">
      <span>状态页 · 403 / 404</span>
    </div>
  </header>

  <main class="error-shell">
    <header class="error-head">
      <p class="eyebrow">STATUS PAGES</p>
      <h1>走错教室了。</h1>
      <p>错误页也要像产品的一部分：说清楚发生了什么、为什么，以及下一步可以做什么。不泄露资源是否存在，也不把用户困在死胡同。</p>
    </header>

    <div class="error-grid error-grid--single">
      <article class="error-card error-card--404">
        <div class="error-card__top">
          <span class="error-code">404</span>
          <span class="error-stamp">未<br>找</span>
        </div>
        <div class="error-card__body">
          <h2>这页教案不存在。</h2>
          <p>链接可能已过期，或内容已被移动。检查地址是否完整；如果是从报告 / 回放中的旧链接进入，请回到任务列表重新打开。</p>
          <div class="error-card__actions">
            <button type="button" class="btn btn--primary" @click="goHome">
              <AppIcon name="home" />回到首页
            </button>
            <button type="button" class="btn btn--secondary" @click="goTasks">查看我的任务</button>
          </div>
        </div>
        <div class="error-card__foot">
          <span>HTTP 404 · NOT FOUND</span>
          <span>保留返回路径</span>
        </div>
      </article>
    </div>

    <div class="error-more">
      <div class="error-mini"><AppIcon name="wifi" /><div><strong>网络断开</strong><span>顶部条 + 重试；不阻塞已加载内容</span></div></div>
      <div class="error-mini"><AppIcon name="alert-triangle" /><div><strong>评测失败</strong><span>说明原因与错误码；不提供手动重跑</span></div></div>
      <div class="error-mini"><AppIcon name="clipboard" /><div><strong>空数据</strong><span>图标 + 标题 + 说明 + 主操作</span></div></div>
    </div>
  </main>

  <footer class="error-foot">
    <span>三尺讲台 · 错误状态示例</span>
    <router-link to="/">返回首页</router-link>
  </footer>
</template>

<style scoped src="../../styles/pages/errors.css"></style>

<style scoped>
.error-grid--single {
  grid-template-columns: minmax(0, 640px);
}
</style>
