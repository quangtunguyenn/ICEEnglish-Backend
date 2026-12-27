// Cloudflare Worker giữ backend trên Render không ngủ (Render tắt sau 15 phút không có truy cập).
// Settings > Variables: BACKEND_URL = https://....onrender.com
// Settings > Triggers > Cron: */10 * * * *
export default {
  async scheduled(event, env, ctx) {
    ctx.waitUntil(
      fetch(`${env.BACKEND_URL}/api/v1/ping`, { signal: AbortSignal.timeout(25000) })
        .then((response) => console.log('ping', response.status))
        .catch((error) => console.log('ping failed', error.message)),
    )
  },
}
