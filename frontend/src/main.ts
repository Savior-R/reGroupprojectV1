import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import './style.css'
import App from './App.vue'
import { router } from './app/router'
import { useAuthStore } from './stores/auth'

// 主题在 style.css 中统一为浅色（米白底 + 墨绿主色），
// 不要再给 <html> 加 dark 类，也不要引入 dark/css-vars.css。
const app = createApp(App)
const pinia = createPinia()
app.use(pinia).use(router).use(ElementPlus)
// 页面刷新后按本地 JWT 同步一次 M2/M3 请求头身份（见 stores/auth.ts）。
useAuthStore(pinia).syncFromToken()
// 等路由解析完再挂载，避免首帧把 /login 当成 AppShell 而请求 /auth/me（无 token 时 401）。
void router.isReady().then(() => app.mount('#app'))
