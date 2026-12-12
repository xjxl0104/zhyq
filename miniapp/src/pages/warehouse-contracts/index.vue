<template><view class="page-wrap">
  <view class="card"><view class="wh-title">加盟协议</view><view v-if="loading" class="wh-note">正在读取协议…</view><view class="wh-note">{{ agreement.joinStatus === 4 ? '上传双方签署的加盟协议，由园区审核确认生效。' : '加盟协议与客户服务合同分别保存；生效后协议不可自行替换。' }}</view><WarehouseFiles v-model="agreementFiles" :max="1" :readonly="agreement.joinStatus !== 4 || busy" @busy="agreementFileBusy=$event"/><button v-if="agreement.joinStatus === 4" class="btn" :disabled="busy||fileBusy||!agreementFiles.length" :loading="busy" @click="saveAgreement">提交加盟协议</button></view>
  <view class="card"><view class="wh-title">客户服务合同</view>
    <view class="wh-note">客户合同由园区统一签署，此处可查询本仓关联的合同。</view>
    <view v-if="error" class="wh-error" role="alert">{{ error }}</view>
    <view v-if="loading" class="wh-note">正在读取合同…</view><view v-if="!loading&&!rows.length&&!error" class="wh-note">暂无服务合同。</view>
    <view v-for="c in rows" :key="c.id" class="contract-row">
      <view class="contract-head">
        <view class="contract-name-wrap">
          <text class="contract-customer">{{c.customerName||'未命名客户'}}</text>
          <text class="contract-mode">{{c.signMode===2?'直签':'园区签'}}</text>
        </view>
        <text class="contract-badge">{{CONTRACT[c.status]||'待确认'}}</text>
      </view>
      <view class="contract-sub">
        <text class="contract-no">{{c.contractNo}}</text>
        <text class="contract-sep">·</text>
        <text>{{c.startDate||'—'}}~{{c.endDate||'—'}}</text>
        <text class="contract-sep">·</text>
        <text>保证金 ¥{{money(c.deposit)}}</text>
      </view>
      <view v-if="c.auditReason" class="contract-audit">审核说明：{{c.auditReason}}</view>
      <view v-if="parseFiles(c.files).length" class="contract-foot">
        <view class="contract-files">
          <button v-for="(f, idx) in parseFiles(c.files)" :key="f.id || idx" class="contract-file-chip" @click="openContractFile(f)">{{shortFileName(f, idx)}}</button>
        </view>
      </view>
    </view>
    <button v-if="error" class="wh-secondary" :disabled="loading" @click="load(page)">刷新重试</button>
  </view><view class="wh-actions wh-pager"><button class="wh-secondary" :disabled="page===1||loading" @click="load(page-1)">上一页</button><view class="wh-note">第 {{page}} 页 · 共 {{total}} 条</view><button class="wh-secondary" :disabled="page*20>=total||loading" @click="load(page+1)">下一页</button></view>
</view></template>
<script>
import { appShareMixin } from '@/utils/share'

export default { mixins: [appShareMixin] }
</script>

<script setup>
import {reactive,ref,computed} from 'vue';import {onShow} from '@dcloudio/uni-app';import {warehouseApi} from '@/api/warehouse';import WarehouseFiles from '@/components/WarehouseFiles.vue';import {CONTRACT,parseFiles,money} from '@/utils/warehouse-ui'
const rows=ref([]),page=ref(1),total=ref(0),loading=ref(false),busy=ref(false),agreementFileBusy=ref(false),error=ref(''),agreementFiles=ref([])
const fileBusy=computed(()=>agreementFileBusy.value),agreementSnapshot=ref('[]')
const agreement=reactive({})
async function load(next=page.value){
  if(loading.value)return
  loading.value=true;error.value=''
  try{
    const [r,a]=await Promise.all([warehouseApi.contracts({pageNo:next,pageSize:20}),warehouseApi.agreement()])
    rows.value=r.records||[];total.value=r.total||0;page.value=next;Object.assign(agreement,a)
    // Returning from preview or the file chooser must not replace an unsaved attachment.
    if(JSON.stringify(agreementFiles.value)===agreementSnapshot.value){
      agreementFiles.value=a.file?[a.file]:[];agreementSnapshot.value=JSON.stringify(agreementFiles.value)
    }
  }catch(e){error.value=e.message||'合同读取失败，请重试'}finally{loading.value=false}
}
async function saveAgreement(){if(busy.value||fileBusy.value||!agreementFiles.value.length)return;busy.value=true;error.value='';try{await warehouseApi.uploadAgreement('file:'+agreementFiles.value[0].id);agreementSnapshot.value=JSON.stringify(agreementFiles.value);uni.showToast({title:'协议已提交',icon:'success'})}catch(e){error.value=e.message||'协议提交失败，请重试'}finally{busy.value=false}}
function shortFileName(file, idx){const raw=String(file?.name||file?.originalName||'').trim();if(!raw||/^tmp_[0-9a-f]{12,}/i.test(raw))return `签署件${idx>0?idx+1:''}`;return raw.length>16?raw.slice(0,14)+'…':raw}
async function openContractFile(file){error.value='';try{await warehouseApi.openFile(file.id,file.name||file.originalName)}catch(e){error.value=e.message||'文件打开失败，请重试'}}
onShow(()=>{if(!busy.value&&!fileBusy.value)return load()})
</script><style scoped>@import '../../styles/warehouse.css';
.contract-form{padding:24rpx 0;border-top:1rpx solid #e6eaf3;border-bottom:1rpx solid #e6eaf3;margin-top:24rpx}
.contract-row{padding:18rpx 0;border-bottom:1rpx solid #ebeef6}
.contract-row:last-child{border-bottom:0;padding-bottom:6rpx}
.contract-head{display:flex;align-items:center;justify-content:space-between;gap:12rpx}
.contract-name-wrap{display:flex;align-items:center;gap:10rpx;min-width:0;flex:1}
.contract-customer{font-size:28rpx;font-weight:600;color:#17203e;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.contract-mode{flex-shrink:0;font-size:20rpx;color:#52617c;background:#f2f5fb;padding:2rpx 10rpx;border-radius:6rpx}
.contract-badge{flex-shrink:0;font-size:22rpx;color:#2e47cc;background:#eef1ff;padding:4rpx 12rpx;border-radius:8rpx;font-weight:500}
.contract-sub{margin-top:8rpx;display:flex;flex-wrap:wrap;align-items:center;gap:6rpx;font-size:23rpx;color:#58617d;line-height:1.45}
.contract-no{font-family:monospace;color:#33415c}
.contract-sep{color:#b0b8cc}
.contract-audit{margin-top:8rpx;font-size:23rpx;color:#a3293e;background:#fff4f5;padding:8rpx 12rpx;border-radius:8rpx;line-height:1.45}
.contract-foot{margin-top:10rpx;display:flex;align-items:center;justify-content:space-between;gap:12rpx;flex-wrap:wrap}
.contract-files{display:flex;align-items:center;flex-wrap:wrap;gap:10rpx;min-width:0;flex:1}
.contract-file-chip{margin:0;padding:4rpx 14rpx;font-size:22rpx;line-height:1.5;color:#2e47cc;background:#f4f7ff;border:1rpx solid #dbe3ff;border-radius:8rpx;max-width:340rpx;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.contract-file-chip::after,.contract-op-btn::after{border:0}
.contract-ops{display:flex;align-items:center;gap:10rpx;flex-shrink:0}
.contract-op-btn{margin:0;padding:6rpx 16rpx;font-size:22rpx;line-height:1.5;color:#2e47cc;background:#eef1ff;border-radius:8rpx}
.contract-op-btn.primary{background:#3857f5;color:#fff}
</style>
