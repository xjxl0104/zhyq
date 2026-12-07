<template>
  <el-dialog
    :model-value="modelValue"
    title="缴费汇总 · 钉钉联动配置（开票通知 + 自动收票机器人）"
    width="700px"
    destroy-on-close
    append-to-body
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <el-tabs v-model="activeTab" class="dt-tabs">
      <!-- Tab 1: 自定义 Webhook 开票通知推送 -->
      <el-tab-pane label="开票通知推送（Webhook）" name="webhook">
        <el-alert
          type="success"
          :closable="false"
          show-icon
          style="margin-bottom: 14px"
          title="零配置一键回传：除「租金」外，水电垃圾费、物业管理费导入回执后会自动发钉钉开票卡片，并在卡片底部自动附带「📤 点此传发票」按钮——财务在钉钉里点一下即可免登录选 PDF/OFD/图片直传，自动归档到对应月份缴费单，无需配置钉钉开放平台！"
        />

        <el-form v-loading="loading" :model="form" label-width="124px" size="small">
          <el-form-item label="启用自动通知">
            <el-switch
              v-model="form.enabled"
              :active-value="1"
              :inactive-value="0"
              active-text="导入非租金回执后自动推送钉钉"
              inactive-text="已停用"
            />
          </el-form-item>

          <el-form-item label="机器人 Webhook" :required="form.enabled === 1">
            <el-input
              v-model="form.webhookUrl"
              placeholder="https://oapi.dingtalk.com/robot/send?access_token=..."
              clearable
            />
            <div class="hint">
              在钉钉群 → 群设置 → 智能群助手 → 添加自定义机器人（Webhook），复制 Webhook 地址粘贴到此处。
            </div>
          </el-form-item>

          <el-form-item label="加签密钥 Secret">
            <el-input
              v-model="form.secret"
              type="password"
              show-password
              placeholder="选填（若钉钉机器人安全设置勾选了「加签」，请填写 SEC 开头的密钥）"
              clearable
            />
          </el-form-item>

          <el-form-item label="@ 开票同事手机">
            <el-input
              v-model="form.atMobiles"
              placeholder="多个同事手机号请用英文逗号分隔，如：13800138000,13900139000"
              clearable
            />
            <div class="hint">
              填写钉钉群内负责开票同事的绑定手机号，推送开票通知时会自动 @ 提醒对方。
            </div>
          </el-form-item>

          <el-form-item label="@ 群内所有人">
            <el-switch
              v-model="form.atAll"
              :active-value="1"
              :inactive-value="0"
              active-text="是"
              inactive-text="否"
            />
          </el-form-item>

          <el-form-item label="通知标题前缀">
            <el-input v-model="form.titlePrefix" placeholder="【园区缴费回执·开票通知】" />
          </el-form-item>

          <el-form-item label="补充说明">
            <el-input
              v-model="form.remark"
              type="textarea"
              :rows="2"
              placeholder="选填，将附带显示在每条开票通知底部，如：请于3个工作日内完成开票并在群里@收票机器人上传发票"
            />
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <!-- Tab 2: 方案A 钉钉企业内部应用机器人 Stream 长连接自动收票 -->
      <el-tab-pane label="自动收票机器人（Stream 模式）" name="stream">
        <div class="stream-status-box">
          <div class="ss-left">
            <el-tag :type="streamStateMeta.type" effect="dark" size="small">
              {{ streamStateMeta.label }}
            </el-tag>
            <span v-if="streamStatus.lastConnectedAt" class="ss-meta">最近上线：{{ streamStatus.lastConnectedAt }}</span>
            <span v-if="streamStatus.lastMessageAt" class="ss-meta">最近收票：{{ streamStatus.lastMessageAt }}</span>
          </div>
          <div class="ss-actions">
            <el-button size="small" plain :loading="reconnecting" @click="refreshStatus">刷新状态</el-button>
            <el-button
              v-if="form.streamEnabled === 1"
              size="small"
              type="primary"
              plain
              :loading="reconnecting"
              @click="reconnectNow"
            >
              立即重连
            </el-button>
          </div>
        </div>
        <el-alert
          v-if="streamStatus.lastError"
          type="error"
          show-icon
          :closable="false"
          style="margin-bottom: 12px"
          :title="`最近连接异常：${streamStatus.lastError}`"
        />

        <el-alert
          type="success"
          :closable="false"
          show-icon
          style="margin-bottom: 12px"
          title="免手工写账期：同事在群里 @机器人 发发票（或私聊机器人发 PDF/OFD/图片），系统会自动检索全账期「未开票单据池」核对购销方与含税金额，唯一命中直接归档并标为「已开票」；如多月金额相同均未开票，机器人会在群里列出选项，回复 1/2 即可完成归档。"
        />

        <el-form v-loading="loading" :model="form" label-width="136px" size="small">
          <el-form-item label="启用自动收票机器人">
            <el-switch
              v-model="form.streamEnabled"
              :active-value="1"
              :inactive-value="0"
              active-text="保持钉钉 Stream 长连接实时收票"
              inactive-text="已停用"
            />
          </el-form-item>

          <el-form-item label="AppKey (ClientId)" :required="form.streamEnabled === 1">
            <el-input
              v-model="form.appKey"
              placeholder="钉钉开放平台 → 企业内部应用 → 凭证与基础信息中的 Client ID / AppKey"
              clearable
            />
          </el-form-item>

          <el-form-item label="AppSecret (Secret)" :required="form.streamEnabled === 1">
            <el-input
              v-model="form.appSecret"
              type="password"
              show-password
              placeholder="企业内部应用的 Client Secret / AppSecret"
              clearable
            />
          </el-form-item>

          <el-form-item label="RobotCode（选填）">
            <el-input
              v-model="form.robotCode"
              placeholder="留空默认与 AppKey 一致（一般企业内部应用机器人 RobotCode 即 AppKey）"
              clearable
            />
          </el-form-item>

          <el-form-item label="限定收票群 ID（选填）">
            <el-input
              v-model="form.allowedConversationIds"
              placeholder="留空表示机器人所在群和单聊均可收票；如需限定群，多个 conversationId 用逗号分隔"
              clearable
            />
          </el-form-item>
        </el-form>

        <el-collapse style="margin-top: 8px">
          <el-collapse-item title="钉钉开放平台 3 步配置指南（由公司钉钉管理员操作，约 2 分钟）" name="guide">
            <ol class="guide-list">
              <li>登录 <b>钉钉开放平台</b>（open-dev.dingtalk.com）→ 应用开发 → <b>企业内部应用</b> → 创建应用，进入「凭证与基础信息」复制 <b>Client ID (AppKey)</b> 和 <b>Client Secret (AppSecret)</b> 填到上方。</li>
              <li>在左侧「添加应用能力」中添加 <b>机器人</b>：开启机器人配置，消息接收模式选择 <b>Stream 模式</b>（无需填写公网回调地址），并发布应用版本。</li>
              <li>在「权限管理」确认开启机器人接收/下载文件与回复消息权限，然后把该机器人添加到开票钉钉群即可。之后同事在群里 <b>@机器人</b> 发发票图片/文件，或<b>直接私聊机器人发送 PDF/OFD 发票</b>，系统就会自动归档到对应账期缴费单！</li>
            </ol>
          </el-collapse-item>
        </el-collapse>
      </el-tab-pane>
    </el-tabs>

    <template #footer>
      <div class="dlg-foot">
        <div style="display: flex; gap: 8px">
          <el-button
            v-if="activeTab === 'webhook'"
            type="warning"
            plain
            :loading="testing"
            @click="sendTest"
          >
            发送测试通知
          </el-button>
          <el-button
            v-else
            type="warning"
            plain
            :loading="testingStream"
            @click="testStream"
          >
            测试 Stream 凭证连通性
          </el-button>
        </div>
        <div>
          <el-button @click="$emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { noticeAiApi } from '@/api/energy'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  defaultTab: { type: String, default: 'webhook' }
})
const emit = defineEmits(['update:modelValue', 'saved'])

const activeTab = ref('webhook')
const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const testingStream = ref(false)
const reconnecting = ref(false)

const form = reactive({
  enabled: 0,
  webhookUrl: '',
  secret: '',
  atMobiles: '',
  atAll: 0,
  titlePrefix: '【园区缴费回执·开票通知】',
  remark: '',
  streamEnabled: 0,
  appKey: '',
  appSecret: '',
  robotCode: '',
  allowedConversationIds: ''
})

const streamStatus = reactive({
  streamEnabled: false,
  configured: false,
  state: 'STOPPED',
  connected: false,
  lastConnectedAt: '',
  lastMessageAt: '',
  lastError: '',
  pendingCount: 0
})

const streamStateMeta = computed(() => {
  if (streamStatus.state === 'CONNECTED') return { type: 'success', label: 'Stream 机器人：在线已连接' }
  if (streamStatus.state === 'CONNECTING' || streamStatus.state === 'RECONNECTING') {
    return { type: 'warning', label: 'Stream 机器人：连接中...' }
  }
  if (streamStatus.state === 'ERROR') return { type: 'danger', label: 'Stream 机器人：连接异常' }
  return { type: 'info', label: 'Stream 机器人：未启用' }
})

async function load() {
  loading.value = true
  try {
    const [data, st] = await Promise.all([
      noticeAiApi.getDingTalkConfig(),
      noticeAiApi.getDingTalkStreamStatus().catch(() => null)
    ])
    Object.assign(form, {
      enabled: data?.enabled === 1 ? 1 : 0,
      webhookUrl: data?.webhookUrl || '',
      secret: data?.secret || '',
      atMobiles: data?.atMobiles || '',
      atAll: data?.atAll === 1 ? 1 : 0,
      titlePrefix: data?.titlePrefix || '【园区缴费回执·开票通知】',
      remark: data?.remark || '',
      streamEnabled: data?.streamEnabled === 1 ? 1 : 0,
      appKey: data?.appKey || '',
      appSecret: data?.appSecret || '',
      robotCode: data?.robotCode || '',
      allowedConversationIds: data?.allowedConversationIds || ''
    })
    if (st) Object.assign(streamStatus, st)
  } finally {
    loading.value = false
  }
}

async function refreshStatus() {
  reconnecting.value = true
  try {
    const st = await noticeAiApi.getDingTalkStreamStatus()
    if (st) Object.assign(streamStatus, st)
  } finally {
    reconnecting.value = false
  }
}

async function reconnectNow() {
  reconnecting.value = true
  try {
    const st = await noticeAiApi.reconnectDingTalkStream()
    if (st) Object.assign(streamStatus, st)
    ElMessage.success('已发起重连，请 2 秒后点「刷新状态」确认在线')
  } finally {
    reconnecting.value = false
  }
}

async function save() {
  if (form.enabled === 1 && !form.webhookUrl?.trim()) {
    activeTab.value = 'webhook'
    return ElMessage.warning('启用开票通知时请填写钉钉机器人 Webhook 地址')
  }
  if (form.streamEnabled === 1 && (!form.appKey?.trim() || !form.appSecret?.trim())) {
    activeTab.value = 'stream'
    return ElMessage.warning('启用自动收票机器人时请填写 AppKey 和 AppSecret')
  }
  saving.value = true
  try {
    const saved = await noticeAiApi.saveDingTalkConfig({ ...form })
    ElMessage.success(form.streamEnabled === 1 ? '钉钉配置已保存，收票机器人正在自动连接' : '钉钉配置已保存')
    emit('saved', saved)
    emit('update:modelValue', false)
  } finally {
    saving.value = false
  }
}

async function sendTest() {
  if (!form.webhookUrl?.trim()) {
    return ElMessage.warning('请先填写钉钉机器人 Webhook 地址后再测试')
  }
  testing.value = true
  try {
    const res = await noticeAiApi.testDingTalkConfig({ ...form })
    ElMessage.success(res?.message || '测试通知已发送，请在钉钉群查收')
  } finally {
    testing.value = false
  }
}

async function testStream() {
  if (!form.appKey?.trim() || !form.appSecret?.trim()) {
    return ElMessage.warning('请先填写 AppKey 和 AppSecret 后再测试')
  }
  testingStream.value = true
  try {
    const res = await noticeAiApi.testDingTalkStream({ ...form })
    ElMessage.success(res?.message || 'Stream 凭证校验成功')
  } finally {
    testingStream.value = false
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      activeTab.value = props.defaultTab || 'webhook'
      load()
    }
  },
  { immediate: true }
)
</script>

<style scoped>
.dt-tabs { margin-top: -6px; }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.5; margin-top: 4px; }
.dlg-foot { display: flex; align-items: center; justify-content: space-between; width: 100%; }
.stream-status-box {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 10px 12px; margin-bottom: 12px; border-radius: 8px;
  background: var(--el-fill-color-lighter); border: 1px solid var(--el-border-color-lighter);
}
.ss-left { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.ss-meta { font-size: 12px; color: var(--el-text-color-secondary); }
.ss-actions { display: flex; gap: 6px; }
.guide-list { margin: 0; padding-left: 18px; font-size: 12.5px; line-height: 1.75; color: var(--el-text-color-regular); }
.guide-list li { margin-bottom: 6px; }
</style>
