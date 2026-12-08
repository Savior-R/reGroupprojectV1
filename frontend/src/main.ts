import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import './style.css'
import App from './App.vue'
import { router } from './app/router'
import { useAuthStore } from './stores/auth'
import { logger } from './utils/logger'

// 只记录错误的可诊断字段，避免把任意响应体 / 业务对象整包写进日志。
function errorSummary(error: unknown): Record<string, unknown> {
  if (error instanceof Error) {
    return { name: error.name, message: error.message, stack: error.stack }
  }
  return { value: String(error) }
}

// 主题在 style.css 中统一为浅色（米白底 + 墨绿主色），
// 不要再给 <html> 加 dark 类，也不要引入 dark/css-vars.css。
const app = createApp(App)
const pinia = createPinia()
app.use(pinia).use(router).use(ElementPlus)

// 全局错误统一进结构化日志（09 §8.2）；页面级业务错误仍由 ApiError 处理。
app.config.errorHandler = (error, _instance, info) => {
  logger.error('vue_error', { info, error: errorSummary(error) })
}
window.addEventListener('error', (event) => {
  logger.error('window_error', {
    message: event.message,
    source: event.filename,
    line: event.lineno,
    column: event.colno,
  })
})
window.addEventListener('unhandledrejection', (event) => {
  logger.error('unhandled_rejection', { reason: errorSummary(event.reason) })
})
logger.info('app_started', {
  mode: import.meta.env.MODE,
  api_base: import.meta.env.VITE_API_BASE_URL ?? '(vite proxy)',
  log_level: import.meta.env.VITE_LOG_LEVEL ?? '(default)',
})
// 页面刷新后按本地 JWT 同步一次 M2/M3 请求头身份（见 stores/auth.ts）。
useAuthStore(pinia).syncFromToken()
// 等路由解析完再挂载，避免首帧把 /login 当成 AppShell 而请求 /auth/me（无 token 时 401）。
void router.isReady().then(() => app.mount('#app'))
