/**
 * J24 / Q-30：核心流程压测与故障（饱和）场景的可复跑入口。
 *
 * 只依赖 Node 22 内置 fetch，不需要额外的压测工具；阈值与场景全部来自同目录的
 * j24-thresholds.json（冻结值），因此「同一份配置 + 同一份数据集」可以反复跑并比较。
 *
 * 用法（后端与数据集准备好之后）：
 *   node scripts/perf/j24-run.mjs                 # 跑全部场景
 *   node scripts/perf/j24-run.mjs companies-list  # 只跑指定场景
 *   node scripts/perf/j24-run.mjs --out E:/AICache/j24-perf-report.json
 *
 * 需要的环境变量：
 *   E2E_EMAIL / E2E_PASSWORD   Owner 凭据（仓库不内置默认密码）
 *   E2E_API_BASE               默认 http://127.0.0.1:8080
 *   E2E_PSQL / E2E_DB_*        可选：写入场景结束后的数据清理（psql）
 *
 * 说明：`/actuator/metrics` 未在默认暴露清单内，连接池峰值只能在后端以
 * MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,info,metrics 启动时采样；
 * 未开启时结果里 poolActivePeak 为 null，不伪造数值。
 */
import { execSync } from 'node:child_process'
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const config = JSON.parse(readFileSync(resolve(here, 'j24-thresholds.json'), 'utf8'))

const API = process.env.E2E_API_BASE || 'http://127.0.0.1:8080'
const email = process.env.E2E_EMAIL
const password = process.env.E2E_PASSWORD
const PSQL = process.env.E2E_PSQL || 'E:\\AICache\\postgres\\pgsql\\bin\\psql.exe'
const DB = {
  host: process.env.E2E_DB_HOST || '127.0.0.1',
  port: process.env.E2E_DB_PORT || '55432',
  user: process.env.E2E_DB_USER || 'postgres',
  password: process.env.E2E_DB_PASSWORD || 'postgres',
  name: process.env.E2E_DB_NAME || 'pcb_j24_e2e'
}

const args = process.argv.slice(2)
const outIndex = args.indexOf('--out')
const outFile = outIndex >= 0 ? args[outIndex + 1] : 'E:/AICache/j24-perf-report.json'
// 只把「场景名」当过滤条件：`--out` 后面的路径不是场景，J25 复跑时曾因此报「没有匹配的场景」
const only = args.filter((arg, index) => !arg.startsWith('--') && index !== outIndex + 1)

if (!email || !password) {
  console.error('缺少 E2E_EMAIL / E2E_PASSWORD：Owner 凭据只从环境变量读取')
  process.exit(2)
}

async function login() {
  const csrfResponse = await fetch(`${API}/api/v1/auth/csrf`)
  const csrfBody = await csrfResponse.json()
  const csrf = csrfBody.data.csrfToken
  // CSRF 是双提交：除了请求头，服务端还在 /auth/csrf 下发 pcb_csrf cookie（J05 密钥链路），
  // 裸 fetch 没有 cookie jar，必须自己回传，否则登录被 401 CSRF_TOKEN_INVALID 拒绝。
  const cookieHeader = (csrfResponse.headers.getSetCookie?.() ?? [])
    .map((cookie) => cookie.split(';')[0])
    .join('; ')
  const response = await fetch(`${API}/api/v1/auth/login`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-Token': csrf,
      ...(cookieHeader ? { Cookie: cookieHeader } : {})
    },
    body: JSON.stringify({ email, password })
  })
  if (response.status !== 200) throw new Error(`login failed: ${response.status}`)
  return (await response.json()).data.accessToken
}

function percentile(sorted, p) {
  if (sorted.length === 0) return 0
  const index = Math.min(sorted.length - 1, Math.floor((p / 100) * sorted.length))
  return sorted[index]
}

async function poolActivePeak(auth) {
  try {
    // /actuator/metrics 在默认拒绝策略下需要认证（只有 /actuator/health* 匿名可达），
    // 用同一个 Owner 令牌采样即可；未暴露 metrics 时返回 null，不伪造数值。
    const response = await fetch(`${API}/actuator/metrics/hikaricp.connections.active`, { headers: auth })
    if (response.status !== 200) return null
    return (await response.json()).measurements?.[0]?.value ?? null
  } catch {
    return null
  }
}

/** 一个场景内按并发持续打点：每 worker 串行发请求，收集延迟与状态码。 */
async function drive({ concurrency, durationMs, request }) {
  const latencies = []
  const statuses = new Map()
  let poolPeak = null
  const deadline = Date.now() + durationMs

  const worker = async () => {
    while (Date.now() < deadline) {
      const started = performance.now()
      try {
        const status = await request()
        latencies.push(performance.now() - started)
        statuses.set(status, (statuses.get(status) ?? 0) + 1)
      } catch (error) {
        latencies.push(performance.now() - started)
        statuses.set(`ERR:${error.message}`, (statuses.get(`ERR:${error.message}`) ?? 0) + 1)
      }
    }
  }

  const sampler = setInterval(async () => {
    const active = await poolActivePeak(auth)
    if (typeof active === 'number') poolPeak = Math.max(poolPeak ?? 0, active)
  }, 500)

  await Promise.all(Array.from({ length: concurrency }, worker))
  clearInterval(sampler)

  const sorted = [...latencies].sort((a, b) => a - b)
  const total = sorted.length
  const failures = [...statuses.entries()]
    .filter(([key]) => !String(key).startsWith('2'))
    .reduce((sum, [, count]) => sum + count, 0)
  return {
    samples: total,
    rps: Number((total / (durationMs / 1000)).toFixed(1)),
    p50: Math.round(percentile(sorted, 50)),
    p95: Math.round(percentile(sorted, 95)),
    p99: Math.round(percentile(sorted, 99)),
    max: Math.round(sorted[sorted.length - 1] ?? 0),
    errorRatePct: total === 0 ? 0 : Number(((failures / total) * 100).toFixed(2)),
    statuses: Object.fromEntries(statuses)
  }
}

function evaluate(result, slo) {
  const failures = []
  if (result.p95 > slo.p95Ms) failures.push(`p95 ${result.p95}ms > ${slo.p95Ms}ms`)
  if (result.p99 > slo.p99Ms) failures.push(`p99 ${result.p99}ms > ${slo.p99Ms}ms`)
  if (slo.p50Ms !== undefined && result.p50 > slo.p50Ms) failures.push(`p50 ${result.p50}ms > ${slo.p50Ms}ms`)
  if (result.errorRatePct > slo.errorRatePct) failures.push(`错误率 ${result.errorRatePct}% > ${slo.errorRatePct}%`)
  return failures
}

function cleanupWriteScenario() {
  const sql = "DELETE FROM companies WHERE domain LIKE 'j24-perf-%'"
  try {
    execSync(`"${PSQL}" -h ${DB.host} -p ${DB.port} -U ${DB.user} -d ${DB.name} -c "${sql}"`, {
      shell: 'cmd.exe',
      stdio: 'ignore',
      env: { ...process.env, PGPASSWORD: DB.password }
    })
    return 'cleaned via psql'
  } catch {
    return `手动清理：${sql}`
  }
}

const token = await login()
const auth = { Authorization: `Bearer ${token}` }
const runId = Date.now()

const scenarios = config.scenarios.filter((scenario) => only.length === 0 || only.includes(scenario.name))
if (scenarios.length === 0) {
  console.error(`没有匹配的场景：${only.join(', ')}`)
  process.exit(2)
}

const report = {
  generatedAt: new Date().toISOString(),
  api: API,
  dataset: config.dataset,
  environment: config.environment,
  frozenAt: config.frozenAt,
  results: []
}

for (const scenario of scenarios) {
  let request
  if (scenario.name === 'companies-list') {
    request = async () => {
      const response = await fetch(`${API}/api/v1/companies?page=1&size=20`, { headers: auth })
      await response.arrayBuffer()
      return response.status
    }
  } else if (scenario.name === 'dashboard-overview') {
    request = async () => {
      const response = await fetch(`${API}/api/v1/dashboard/overview?days=30`, { headers: auth })
      await response.arrayBuffer()
      return response.status
    }
  } else if (scenario.name === 'analytics-email') {
    request = async () => {
      const response = await fetch(`${API}/api/v1/analytics/email-performance?days=30`, { headers: auth })
      await response.arrayBuffer()
      return response.status
    }
  } else if (scenario.name === 'company-write') {
    let counter = 0
    request = async () => {
      counter += 1
      const suffix = `${runId}-${counter}-${Math.random().toString(36).slice(2, 8)}`
      const response = await fetch(`${API}/api/v1/companies`, {
        method: 'POST',
        headers: { ...auth, 'Content-Type': 'application/json', 'Idempotency-Key': `j24-perf-${suffix}` },
        body: JSON.stringify({
          companyName: `J24 Perf Company ${suffix}`,
          website: `https://j24-perf-${suffix}.example`,
          source: 'MANUAL',
          sourceNote: 'J24 load test fixture'
        })
      })
      await response.arrayBuffer()
      return response.status
    }
  } else if (scenario.name === 'saturation-recovery') {
    const saturated = await drive({
      concurrency: scenario.concurrency,
      durationMs: scenario.durationMs,
      request: async () => {
        const response = await fetch(`${API}/api/v1/companies?page=1&size=20`, { headers: auth })
        await response.arrayBuffer()
        return response.status
      }
    })
    const recovered = await drive({
      concurrency: scenario.recoveryConcurrency,
      durationMs: scenario.recoveryDurationMs,
      request: async () => {
        const response = await fetch(`${API}/api/v1/companies?page=1&size=20`, { headers: auth })
        await response.arrayBuffer()
        return response.status
      }
    })
    const baselineSlo = config.scenarios.find((item) => item.name === 'companies-list').slo
    const failures = [...evaluate(recovered, { ...baselineSlo, p95Ms: Math.round(baselineSlo.p95Ms * 1.5) })]
    // 饱和期：503 是 Q-03 约定的受控拒绝，单独给预算；401/500/超时一律算失败（J24 曾把容量失败
    // 落成 401/500，客户端会误刷新或误判服务故障）。
    const controlled503 = saturated.statuses['503'] ?? 0
    const controlledRate = Number(((controlled503 / Math.max(1, saturated.samples)) * 100).toFixed(2))
    const uncontrolled = Object.entries(saturated.statuses).filter(
      ([key]) => !key.startsWith('2') && key !== '503'
    )
    if (uncontrolled.length > 0) failures.push(`饱和期出现非受控错误：${JSON.stringify(Object.fromEntries(uncontrolled))}`)
    if (controlledRate > scenario.slo.controlled503RatePct) {
      failures.push(`受控 503 ${controlledRate}% > ${scenario.slo.controlled503RatePct}%`)
    }
    if (saturated.p95 > scenario.slo.p95Ms) failures.push(`饱和 p95 ${saturated.p95}ms > ${scenario.slo.p95Ms}ms`)
    if (saturated.p99 > scenario.slo.p99Ms) failures.push(`饱和 p99 ${saturated.p99}ms > ${scenario.slo.p99Ms}ms`)
    report.results.push({
      name: scenario.name,
      description: scenario.description,
      saturated,
      recovered,
      controlled503RatePct: controlledRate,
      slo: scenario.slo,
      verdict: failures.length === 0 ? 'PASS' : 'FAIL',
      failures
    })
    console.log(`${scenario.name}: saturated p95=${saturated.p95}ms / recovered p95=${recovered.p95}ms -> ${failures.length === 0 ? 'PASS' : 'FAIL'}`)
    continue
  } else {
    console.warn(`跳过未实现的场景：${scenario.name}`)
    continue
  }

  const result = await drive({ concurrency: scenario.concurrency, durationMs: scenario.durationMs, request })
  const failures = evaluate(result, scenario.slo)
  report.results.push({
    name: scenario.name,
    description: scenario.description,
    concurrency: scenario.concurrency,
    durationMs: scenario.durationMs,
    ...result,
    poolActivePeak: await poolActivePeak(auth),
    slo: scenario.slo,
    verdict: failures.length === 0 ? 'PASS' : 'FAIL',
    failures
  })
  console.log(
    `${scenario.name}: n=${result.samples} rps=${result.rps} p50=${result.p50}ms p95=${result.p95}ms p99=${result.p99}ms err=${result.errorRatePct}% -> ${failures.length === 0 ? 'PASS' : 'FAIL'}`
  )
  if (scenario.name === 'company-write') {
    report.writeCleanup = cleanupWriteScenario()
  }
}

const failed = report.results.filter((item) => item.verdict !== 'PASS')
report.summary = {
  scenarios: report.results.length,
  passed: report.results.length - failed.length,
  failed: failed.length
}

mkdirSync(dirname(outFile), { recursive: true })
writeFileSync(outFile, JSON.stringify(report, null, 2), 'utf8')
console.log(`\n${report.summary.passed}/${report.summary.scenarios} PASS，报告：${outFile}`)
process.exit(failed.length === 0 ? 0 : 1)
