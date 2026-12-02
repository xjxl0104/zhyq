<template>
  <el-dialog
    :model-value="modelValue"
    title="缴费汇总 · 钉钉自动开票通知配置"
    width="640px"
    destroy-on-close
    append-to-body
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <el-alert
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 14px"
      title="触发规则：除「租金」以外，水电及垃圾费、物业管理费等缴费通知单导入回执后，系统会自动发送开票通知到下方配置的钉钉群，并自动附带合同基础台账中的租户开票信息。"
    />

    <el-form v-loading="loading" :model="form" label-width="120px" size="small">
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
          placeholder="选填，将附带显示在每条开票通知底部，如：请于3个工作日内完成开票并上传系统"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <div class="dlg-foot">
        <el-button type="warning" plain :loading="testing" @click="sendTest">发送测试通知</el-button>
        <div>
          <el-button @click="$emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { noticeAiApi } from '@/api/energy'

const props = defineProps({
  modelValue: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'saved'])

const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const form = reactive({
  enabled: 0,
  webhookUrl: '',
  secret: '',
  atMobiles: '',
  atAll: 0,
  titlePrefix: '【园区缴费回执·开票通知】',
  remark: ''
})

async function load() {
  loading.value = true
  try {
    const data = await noticeAiApi.getDingTalkConfig()
    Object.assign(form, {
      enabled: data?.enabled === 1 ? 1 : 0,
      webhookUrl: data?.webhookUrl || '',
      secret: data?.secret || '',
      atMobiles: data?.atMobiles || '',
      atAll: data?.atAll === 1 ? 1 : 0,
      titlePrefix: data?.titlePrefix || '【园区缴费回执·开票通知】',
      remark: data?.remark || ''
    })
  } finally {
    loading.value = false
  }
}

async function save() {
  if (form.enabled === 1 && !form.webhookUrl?.trim()) {
    return ElMessage.warning('启用通知时请填写钉钉机器人 Webhook 地址')
  }
  saving.value = true
  try {
    const saved = await noticeAiApi.saveDingTalkConfig({ ...form })
    ElMessage.success('钉钉开票通知配置已保存')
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

watch(() => props.modelValue, (v) => {
  if (v) load()
})
</script>

<style scoped>
.hint {
  font-size: 12px;
  color: #64748b;
  line-height: 1.5;
  margin-top: 3px;
}
.dlg-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
}
</style>
