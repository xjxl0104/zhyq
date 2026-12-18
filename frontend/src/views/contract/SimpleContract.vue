<template>
  <div class="page-container">
    <!-- 顶部概览 -->
    <div class="summary-grid">
      <div class="summary-item">
        <span>简易合同总数</span>
        <strong>{{ list.length }} 份</strong>
      </div>
      <div class="summary-item ok">
        <span>生效中（在册公司）</span>
        <strong>{{ activeCount }} 份</strong>
      </div>
      <div class="summary-item">
        <span>覆盖楼层</span>
        <strong>{{ usedFloorCount }} 层</strong>
      </div>
      <div class="summary-item">
        <span>已上传附件</span>
        <strong>{{ withAttachCount }} 份</strong>
      </div>
    </div>

    <!-- 按楼层分栏(1楼~8楼 + 已有自定义楼层) -->
    <div class="floor-bar">
      <button type="button" class="floor-pill" :class="{ active: floorFilter === 'all' }" @click="selectFloor('all')">
        <span>全部楼层</span>
        <span class="pill-count">{{ list.length }}</span>
      </button>
      <button v-for="f in floorTabs" :key="f" type="button" class="floor-pill"
              :class="{ active: floorFilter === f }" @click="selectFloor(f)">
        <span>{{ f }}楼（{{ f }}01~）</span>
        <span class="pill-count">{{ floorCounts[f] || 0 }}</span>
      </button>
    </div>

    <!-- 按楼层分组的自编号房号分布墙(X01, X02...) -->
    <div v-if="floorGroups.length" class="floor-board">
      <div v-for="g in floorGroups" :key="g.floor" class="floor-group">
        <div class="floor-group__head">
          <div class="floor-group__title">
            <strong>{{ g.floor }} 楼</strong>
            <span class="muted">自编号房号 {{ g.floor }}01 / {{ g.floor }}02 ...（共 {{ g.items.length }} 间）</span>
          </div>
          <el-button type="primary" plain size="small" @click="openDialog(null, g.floor)">
            <el-icon><Plus /></el-icon>新增 {{ g.floor }} 楼下一房号
          </el-button>
        </div>
        <div class="room-wall">
          <button v-for="item in g.items" :key="item.id" type="button" class="room-chip"
                  :class="chipClass(item.status)" :title="`${item.roomCode} · ${item.companyName}`"
                  @click="openDialog(item)">
            <span class="room-chip__code">{{ item.roomCode }}</span>
            <span class="room-chip__name">{{ item.companyName }}</span>
            <span v-if="Number(item.attachmentCount) > 0" class="room-chip__att">附{{ item.attachmentCount }}</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 查询与列表 -->
    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openDialog(null, floorFilter === 'all' ? 1 : floorFilter)">
          <el-icon><Plus /></el-icon>新增简易合同（自动填充）
        </el-button>
        <el-input v-model="keyword" placeholder="搜索房号(如 112) / 承租人(公司) / 合同号 / 联系人" clearable style="width: 310px" />
        <el-select v-model="statusFilter" placeholder="全部状态" clearable style="width: 120px">
          <el-option label="生效中" :value="1" />
          <el-option label="已到期" :value="2" />
          <el-option label="已注销" :value="3" />
        </el-select>
        <span class="toolbar-tip">支持按标准《租赁合同》模板自动填充房号、租期、面积与租金大小写，一键导出 Word/PDF 或直接打印签署。</span>
      </div>

      <el-table :data="viewRows" v-loading="loading" border stripe size="small" row-key="id">
        <el-table-column type="index" label="序号" width="52" align="center" />
        <el-table-column label="楼层" width="68" align="center">
          <template #default="{ row }">
            <el-tag effect="plain" size="small">{{ row.floorNo }}楼</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="自编号房号" width="94" align="center">
          <template #default="{ row }">
            <strong class="room-code">{{ row.roomCode }}</strong>
          </template>
        </el-table-column>
        <el-table-column label="承租人 / 注册公司" min-width="185" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="lessee-cell">
              <el-tag size="small" :type="resolveRowLesseeType(row) === 'COMPANY' ? 'primary' : 'info'" effect="plain">
                {{ resolveRowLesseeType(row) === 'COMPANY' ? '公司' : '个人' }}
              </el-tag>
              <span>{{ row.companyName }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="regAddress" label="房屋坐落 / 注册地址" min-width="210" show-overflow-tooltip />
        <el-table-column label="面积(㎡)" width="84" align="right">
          <template #default="{ row }">{{ Number(row.rentArea || 0) ? `${row.rentArea} ㎡` : '-' }}</template>
        </el-table-column>
        <el-table-column label="月租(元)" width="96" align="right">
          <template #default="{ row }">
            {{ displayRent(row) ? `¥${money(displayRent(row))}` : '-' }}
          </template>
        </el-table-column>
        <el-table-column label="租赁期限" width="178" align="center">
          <template #default="{ row }">{{ row.startDate || '-' }} ~ {{ row.endDate || '-' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="76" align="center">
          <template #default="{ row }">
            <el-tag :type="statusMeta(row.status).type" size="small">{{ statusMeta(row.status).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="扫描附件" width="92" align="center">
          <template #default="{ row }">
            <el-button link :type="Number(row.attachmentCount) > 0 ? 'success' : 'primary'" @click="openAttachments(row)">
              {{ Number(row.attachmentCount) > 0 ? `附件 (${row.attachmentCount})` : '上传' }}
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="245" fixed="right">
          <template #default="{ row }">
            <el-button link type="success" @click="openContractPreview(row)">合同正文</el-button>
            <el-button link type="primary" :loading="exportingRowId === row.id" @click="downloadRowWord(row)">下载Word</el-button>
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-popconfirm title="确认删除该简易合同?" @confirm="remove(row)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 新增/编辑简易合同工作台（左栏录入变动字段 + 右栏实时自动填充 A4 合同正文） -->
    <el-dialog v-model="dialog.visible" :title="form.id ? `编辑简易合同 · ${form.roomCode}` : '新增简易合同（自动填充合同正文）'"
               width="1260px" top="2vh" destroy-on-close :close-on-click-modal="false">
      <div class="workbench-grid">
        <!-- 左栏：合同变动字段表单 -->
        <div class="workbench-form-col">
          <el-form :model="form" label-width="96px" size="small">
            <div class="sec-title">1. 套用合同模板</div>
            <el-form-item label="合同模板">
              <el-select v-model="form.templateId" placeholder="请选择带正文的合同模板" style="width: 100%" @change="onTemplateChange">
                <el-option v-for="t in bodyTemplates" :key="t.id"
                           :label="`${t.name}${t.isDefault === 1 ? '（默认）' : ''}`" :value="t.id" />
              </el-select>
            </el-form-item>

            <div class="sec-title">2. 核心变动信息（输入即自动填充右侧合同）</div>
            <el-row :gutter="10">
              <el-col :span="12">
                <el-form-item label="所属楼层" required>
                  <el-select v-model="form.floorNo" style="width: 100%" @change="onFloorChange">
                    <el-option v-for="f in floorChoices" :key="f" :label="`${f}楼（${f}01~）`" :value="f" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="自编号房号" required>
                  <div class="room-input-row">
                    <el-input v-model="form.roomCode" placeholder="如 112" @input="onRoomCodeInput" />
                    <el-button v-if="!form.id" plain @click="fetchNextRoom(form.floorNo)">取号</el-button>
                  </div>
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="乙方主体" required>
                  <el-radio-group v-model="form.lesseeType" @change="lesseeTypeTouched = true">
                    <el-radio-button value="PERSONAL">个人（姓名 / 身份证）</el-radio-button>
                    <el-radio-button value="COMPANY">公司（公司名称 / 信用代码 / 法人）</el-radio-button>
                  </el-radio-group>
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item :label="form.lesseeType === 'COMPANY' ? '乙方公司名称' : '乙方姓名'" required>
                  <el-input v-model="form.companyName"
                            :placeholder="form.lesseeType === 'COMPANY' ? '请输入工商注册公司全称' : '请输入承租人个人姓名'"
                            @input="onCompanyNameInput" />
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="房屋坐落">
                  <el-input v-model="form.regAddress" placeholder="如：广州市花都区炭步镇茶塘路5号一楼自编号112房"
                            @input="addressTouched = true" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="建筑面积(㎡)">
                  <el-input-number v-model="form.rentArea" :min="0" :precision="2" :controls="false"
                                   placeholder="如 50" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="租赁用途">
                  <el-input v-model="form.usagePurpose" placeholder="如：仓配" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="起始日期">
                  <el-date-picker v-model="form.startDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="选择起租日" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="到期日期">
                  <el-date-picker v-model="form.endDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="选择到期日" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="快捷租期">
                  <div class="quick-term-row">
                    <el-button size="small" plain @click="applyQuickTerm(11)">11个月</el-button>
                    <el-button size="small" plain @click="applyQuickTerm(12)">1年</el-button>
                    <el-button size="small" plain @click="applyQuickTerm(24)">2年</el-button>
                    <el-button size="small" plain @click="applyQuickTerm(36)">3年</el-button>
                    <span class="quick-term-tip">按起始日期自动算到期日</span>
                  </div>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="月租金(元)">
                  <el-input-number v-model="form.monthlyRent" :min="0" :precision="2" :controls="false"
                                   placeholder="如 2000" style="width: 100%" @change="onMonthlyRentChange" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="租金大写">
                  <el-input v-model="form.monthlyRentUpper" placeholder="自动转换，可微调"
                            @input="rentUpperTouched = true" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="保证金(元)">
                  <el-input-number v-model="form.deposit" :min="0" :precision="2" :controls="false"
                                   placeholder="0或留空显示 /" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="权证号码">
                  <el-input v-model="form.propertyCertNo" placeholder="默认 /" />
                </el-form-item>
              </el-col>
            </el-row>

            <div class="sec-title">3. 签署双方与台账信息（自动同步右侧双栏签章区）</div>
            <el-row :gutter="10">
              <el-col :span="24">
                <el-form-item label="出租人(甲方)">
                  <el-input v-model="form.lessorName" placeholder="广州市昌记供应链有限公司" />
                </el-form-item>
              </el-col>
              <template v-if="form.lesseeType === 'COMPANY'">
                <el-col :span="24">
                  <el-form-item label="统一信用代码">
                    <el-input v-model="form.creditCode" placeholder="公司统一社会信用代码（留空签章处手填）" />
                  </el-form-item>
                </el-col>
                <el-col :span="12">
                  <el-form-item label="法定代表人">
                    <el-input v-model="form.contactName" placeholder="公司法定代表人（选填）" />
                  </el-form-item>
                </el-col>
                <el-col :span="12">
                  <el-form-item label="联系电话">
                    <el-input v-model="form.contactPhone" placeholder="乙方联系电话（选填）" />
                  </el-form-item>
                </el-col>
              </template>
              <template v-else>
                <el-col :span="12">
                  <el-form-item label="身份证号">
                    <el-input v-model="form.idCardNo" placeholder="个人身份证号（选填）" />
                  </el-form-item>
                </el-col>
                <el-col :span="12">
                  <el-form-item label="联系电话">
                    <el-input v-model="form.contactPhone" placeholder="个人联系电话（选填）" />
                  </el-form-item>
                </el-col>
              </template>
              <el-col :span="12">
                <el-form-item label="签订日期">
                  <el-date-picker v-model="form.signDate" type="date" value-format="YYYY-MM-DD"
                                  placeholder="留空手签" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="合同一式份数">
                  <el-input-number v-model="form.copies" :min="1" :max="20" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="合同编号">
                  <el-input v-model="form.contractNo" placeholder="留空自动生成" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="合同状态">
                  <el-select v-model="form.status" style="width: 100%">
                    <el-option label="生效中" :value="1" />
                    <el-option label="已到期" :value="2" />
                    <el-option label="已注销" :value="3" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="甲方法人">
                  <el-input v-model="form.lessorLegalRep" placeholder="留空手签" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="甲方电话">
                  <el-input v-model="form.lessorPhone" placeholder="留空手签" />
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="备注">
                  <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="可填写工商注册进度、关联正式租户等" />
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="盖章扫描件">
                  <FileUpload v-model="formFiles" biz-type="simple_contract" :biz-id="form.id || undefined"
                              accept=".pdf,.doc,.docx,.xls,.xlsx,.jpg,.jpeg,.png,.zip,.rar" />
                </el-form-item>
              </el-col>
            </el-row>
          </el-form>
        </div>

        <!-- 右栏：合同正文实时自动填充与手工微调 -->
        <div class="workbench-preview-col">
          <div class="preview-mode-bar">
            <el-radio-group v-model="dialog.bodyMode" size="small">
              <el-radio-button value="preview">A4 自动填充预览</el-radio-button>
              <el-radio-button value="custom">微调合同正文</el-radio-button>
            </el-radio-group>
            <div class="mode-bar-right">
              <el-tag v-if="customBodyEnabled" type="warning" size="small" effect="plain">已启用自定义微调正文</el-tag>
              <el-button v-if="customBodyEnabled" link type="primary" size="small" @click="resetToTemplateSync">
                恢复按左侧字段自动填充
              </el-button>
            </div>
          </div>

          <div v-if="dialog.bodyMode === 'preview'" class="workbench-preview-stage">
            <ContractPaperPreview
              ref="editorPreviewRef"
              :source-text="previewSourceText"
              :vars="liveVars"
              :filename="liveExportFilename"
              title-label="合同正文实时填充预览"
              subtitle="蓝色下划线为自动填充项，导出 Word 与打印均为规范黑白排版"
              compact
            />
          </div>

          <div v-else class="workbench-custom-editor">
            <el-alert type="info" :closable="false" show-icon style="margin-bottom: 8px">
              普通签约建议保持「自动填充」模式；如需针对本份合同单独增改条款，可直接在下方修改（保留 [[租金表]] 即可继续渲染规范租金表格）。
            </el-alert>
            <el-input
              v-model="customBodyText"
              type="textarea"
              :rows="25"
              class="custom-body-textarea"
              @input="onCustomBodyEdit"
            />
          </div>
        </div>
      </div>

      <template #footer>
        <div class="dialog-footer-bar">
          <span class="footer-hint">提示：保存时会自动存档本次填充好的合同正文，后续随时可重新导出 Word / PDF 或打印。</span>
          <div class="footer-btns">
            <el-button @click="dialog.visible = false">取消</el-button>
            <el-button type="success" plain :loading="dialog.saving" @click="save(true)">保存并导出 Word</el-button>
            <el-button type="primary" :loading="dialog.saving" @click="save(false)">保存合同</el-button>
          </div>
        </div>
      </template>
    </el-dialog>

    <!-- 列表快捷查看/导出合同正文弹窗 -->
    <el-dialog v-model="viewDocDlg.visible"
               :title="`合同正文预览 · ${viewDocDlg.row?.roomCode || ''} ${viewDocDlg.row?.companyName || ''}`"
               width="900px" top="3vh" destroy-on-close>
      <div class="view-doc-box">
        <ContractPaperPreview
          :source-text="viewDocSourceText"
          :vars="viewDocVars"
          :filename="viewDocFilename"
          title-label="已生成租赁合同"
          subtitle="可直接导出 Word(.docx)、PDF 或打印盖章"
        />
      </div>
    </el-dialog>

    <!-- 简易合同附件独立查看/上传弹窗 -->
    <el-dialog v-model="attachDialog.visible" :title="`简易合同附件 · ${attachDialog.row?.roomCode || ''} ${attachDialog.row?.companyName || ''}`"
               width="580px" @closed="onAttachClosed">
      <el-alert type="info" :closable="false" show-icon>
        可上传简易合同扫描件、营业执照、场地使用证明等资料；上传即保存，点击下方可下载查看。
      </el-alert>
      <div class="attach-uploader">
        <FileUpload v-model="attachFiles" biz-type="simple_contract" :biz-id="attachDialog.row?.id"
                    accept=".pdf,.doc,.docx,.xls,.xlsx,.jpg,.jpeg,.png,.zip,.rar" />
      </div>
      <div v-if="attachFiles.length" class="attach-downloads">
        <div v-for="file in attachFiles" :key="file.id" class="attach-download">
          <span class="attach-name" :title="file.originalName || file.name">{{ file.originalName || file.name }}</span>
          <el-button link type="primary" :loading="downloadingId === file.id" @click="downloadFile(file)">下载查看</el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { contractTemplateApi, simpleContractApi } from '@/api/contract'
import { fileApi } from '@/api/file'
import { startFileDownload } from '@/utils/fileDownload'
import { money } from '@/utils/format'
import {
  DEFAULT_ADDRESS_PREFIX,
  DEFAULT_LESSOR,
  DEFAULT_USAGE,
  LESSEE_COMPANY,
  LESSEE_PERSONAL,
  STANDARD_LEASE_TEMPLATE,
  buildPropertyAddress,
  buildSimpleContractVars,
  computeEndDate,
  downloadBlobResponse,
  inferLesseeType,
  renderTemplatePlain,
  toChineseMoney
} from '@/utils/contractTemplate'
import FileUpload from '@/components/FileUpload.vue'
import ContractPaperPreview from './components/ContractPaperPreview.vue'

const DEFAULT_FLOORS = [1, 2, 3, 4, 5, 6, 7, 8]
const loading = ref(false)
const list = ref([])
const templates = ref([])
const floorFilter = ref('all')
const keyword = ref('')
const statusFilter = ref(null)
const exportingRowId = ref(null)

const bodyTemplates = computed(() => {
  const withBody = (templates.value || []).filter((t) => t.status === 1 && t.content && t.content.trim())
  return withBody.length ? withBody : [{
    id: null,
    name: '租赁合同（注册公司标准模板）',
    category: '简易合同',
    isDefault: 1,
    content: STANDARD_LEASE_TEMPLATE,
    defaultLessor: DEFAULT_LESSOR,
    defaultAddressPrefix: DEFAULT_ADDRESS_PREFIX,
    defaultUsage: DEFAULT_USAGE
  }]
})

const defaultTemplate = computed(() => {
  const listAll = bodyTemplates.value
  return listAll.find((t) => t.category === '简易合同' && t.isDefault === 1)
    || listAll.find((t) => t.category === '简易合同')
    || listAll[0]
})

function findTemplateById(id) {
  if (!id) return defaultTemplate.value
  return templates.value.find((t) => Number(t.id) === Number(id)) || defaultTemplate.value
}

const floorTabs = computed(() => {
  const set = new Set(DEFAULT_FLOORS)
  list.value.forEach((r) => { if (r.floorNo) set.add(Number(r.floorNo)) })
  return [...set].sort((a, b) => a - b)
})
const floorChoices = computed(() => {
  const set = new Set([...DEFAULT_FLOORS, 9, 10, 11, 12])
  list.value.forEach((r) => { if (r.floorNo) set.add(Number(r.floorNo)) })
  return [...set].sort((a, b) => a - b)
})
const floorCounts = computed(() => {
  const map = {}
  for (const r of list.value) map[r.floorNo] = (map[r.floorNo] || 0) + 1
  return map
})

const activeCount = computed(() => list.value.filter((r) => r.status === 1).length)
const usedFloorCount = computed(() => new Set(list.value.map((r) => r.floorNo)).size)
const withAttachCount = computed(() => list.value.filter((r) => Number(r.attachmentCount) > 0).length)

const viewRows = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return list.value.filter((r) => {
    if (floorFilter.value !== 'all' && Number(r.floorNo) !== Number(floorFilter.value)) return false
    if (statusFilter.value != null && Number(r.status) !== Number(statusFilter.value)) return false
    if (!kw) return true
    return `${r.roomCode || ''} ${r.companyName || ''} ${r.contractNo || ''} ${r.contactName || ''} ${r.creditCode || ''}`
      .toLowerCase().includes(kw)
  })
})

const floorGroups = computed(() => {
  const map = new Map()
  for (const r of viewRows.value) {
    const f = Number(r.floorNo || 1)
    if (!map.has(f)) map.set(f, [])
    map.get(f).push(r)
  }
  if (floorFilter.value !== 'all' && !map.has(Number(floorFilter.value))) {
    map.set(Number(floorFilter.value), [])
  }
  return [...map.entries()].sort((a, b) => a[0] - b[0]).map(([floor, items]) => ({ floor, items }))
})

function selectFloor(f) { floorFilter.value = f }
function resolveRowLesseeType(row) {
  if (row?.lesseeType) return String(row.lesseeType).toUpperCase() === LESSEE_COMPANY ? LESSEE_COMPANY : LESSEE_PERSONAL
  return inferLesseeType(row?.companyName, row?.creditCode)
}
function displayRent(row) {
  return Number(row.monthlyRent || 0) > 0 ? Number(row.monthlyRent) : Number(row.annualFee || 0)
}
function statusMeta(v) {
  if (v === 1) return { label: '生效中', type: 'success' }
  if (v === 2) return { label: '已到期', type: 'warning' }
  return { label: '已注销', type: 'info' }
}
function chipClass(v) {
  if (v === 1) return 'is-active'
  if (v === 2) return 'is-expired'
  return 'is-closed'
}

async function loadTemplates() {
  try {
    templates.value = await contractTemplateApi.list({ status: 1 }) || []
  } catch { /* ignore */ }
}

async function load() {
  loading.value = true
  try {
    list.value = await simpleContractApi.list() || []
  } finally {
    loading.value = false
  }
}

const dialog = reactive({ visible: false, saving: false, bodyMode: 'preview' })
const form = reactive({})
const formFiles = ref([])
const addressTouched = ref(false)
const rentUpperTouched = ref(false)
const lesseeTypeTouched = ref(false)
const customBodyEnabled = ref(false)
const customBodyText = ref('')
const editorPreviewRef = ref(null)

const currentTemplate = computed(() => findTemplateById(form.templateId))
const liveVars = computed(() => buildSimpleContractVars(form, currentTemplate.value))
const templateSourceText = computed(() => currentTemplate.value?.content || STANDARD_LEASE_TEMPLATE)
const previewSourceText = computed(() => (customBodyEnabled.value ? customBodyText.value : templateSourceText.value))
const liveExportFilename = computed(() => {
  const parts = ['租赁合同']
  if (form.roomCode) parts.push(form.roomCode.trim())
  if (form.companyName) parts.push(form.companyName.trim())
  return parts.join('_')
})

watch(() => dialog.bodyMode, (mode) => {
  if (mode === 'custom' && !customBodyEnabled.value) {
    customBodyText.value = renderTemplatePlain(templateSourceText.value, liveVars.value)
  }
})

function onCustomBodyEdit() {
  customBodyEnabled.value = true
}

function resetToTemplateSync() {
  customBodyEnabled.value = false
  customBodyText.value = renderTemplatePlain(templateSourceText.value, liveVars.value)
  dialog.bodyMode = 'preview'
  ElMessage.success('已恢复按左侧字段实时自动填充')
}

function onTemplateChange(tplId) {
  const tpl = findTemplateById(tplId)
  if (!tpl) return
  if (!form.lessorName && tpl.defaultLessor) form.lessorName = tpl.defaultLessor
  if (!form.usagePurpose && tpl.defaultUsage) form.usagePurpose = tpl.defaultUsage
  if (!addressTouched.value) {
    form.regAddress = buildPropertyAddress(tpl.defaultAddressPrefix, form.floorNo, form.roomCode)
  }
  if (!customBodyEnabled.value) {
    customBodyText.value = renderTemplatePlain(tpl.content || STANDARD_LEASE_TEMPLATE, liveVars.value)
  }
}

function onRoomCodeInput() {
  if (!addressTouched.value) {
    form.regAddress = buildPropertyAddress(currentTemplate.value?.defaultAddressPrefix, form.floorNo, form.roomCode)
  }
}

function onCompanyNameInput() {
  if (!lesseeTypeTouched.value) {
    form.lesseeType = inferLesseeType(form.companyName, form.creditCode)
  }
}

function onMonthlyRentChange(val) {
  form.annualFee = Number(val || 0)
  if (!rentUpperTouched.value) {
    form.monthlyRentUpper = toChineseMoney(val)
  }
}

function applyQuickTerm(months) {
  if (!form.startDate) {
    const today = new Date()
    const pad = (n) => String(n).padStart(2, '0')
    form.startDate = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`
  }
  form.endDate = computeEndDate(form.startDate, months)
}

async function fetchNextRoom(floorNo) {
  try {
    const res = await simpleContractApi.nextRoom(floorNo)
    form.roomCode = res.roomCode || `${floorNo}01`
    form.contractNo = res.contractNo || ''
    if (!addressTouched.value) {
      form.regAddress = res.regAddress || buildPropertyAddress(currentTemplate.value?.defaultAddressPrefix, floorNo, form.roomCode)
    }
  } catch { /* ignore */ }
}

function onFloorChange(val) {
  if (!form.id) {
    fetchNextRoom(val)
  } else if (!addressTouched.value) {
    form.regAddress = buildPropertyAddress(currentTemplate.value?.defaultAddressPrefix, val, form.roomCode)
  }
}

async function openDialog(row, presetFloor = 1) {
  if (!templates.value.length) await loadTemplates()
  formFiles.value = []
  dialog.bodyMode = 'preview'
  customBodyEnabled.value = false
  customBodyText.value = ''

  if (row) {
    const tpl = findTemplateById(row.templateId)
    const rentVal = Number(row.monthlyRent || 0) > 0 ? Number(row.monthlyRent) : Number(row.annualFee || 0)
    Object.assign(form, {
      ...row,
      templateId: row.templateId ?? tpl?.id ?? null,
      lesseeType: resolveRowLesseeType(row),
      lessorName: row.lessorName || tpl?.defaultLessor || DEFAULT_LESSOR,
      lessorLegalRep: row.lessorLegalRep || '',
      lessorPhone: row.lessorPhone || '',
      idCardNo: row.idCardNo || '',
      propertyCertNo: row.propertyCertNo || '/',
      usagePurpose: row.usagePurpose || tpl?.defaultUsage || DEFAULT_USAGE,
      rentArea: row.rentArea != null ? Number(row.rentArea) : null,
      monthlyRent: rentVal > 0 ? rentVal : null,
      monthlyRentUpper: row.monthlyRentUpper || (rentVal > 0 ? toChineseMoney(rentVal) : ''),
      deposit: row.deposit != null ? Number(row.deposit) : null,
      signDate: row.signDate || '',
      copies: row.copies || 2,
      annualFee: Number(row.annualFee || rentVal || 0)
    })
    addressTouched.value = Boolean(row.regAddress)
    rentUpperTouched.value = Boolean(row.monthlyRentUpper)
    lesseeTypeTouched.value = Boolean(row.lesseeType)

    // 如果保存过的正文与模板自动渲染结果不一致，则识别为已手工微调
    if (row.renderedContent && row.renderedContent.trim()) {
      const expected = renderTemplatePlain(tpl?.content || STANDARD_LEASE_TEMPLATE, buildSimpleContractVars(form, tpl))
      if (expected.trim() !== row.renderedContent.trim()) {
        customBodyEnabled.value = true
        customBodyText.value = row.renderedContent
      }
    }

    dialog.visible = true
    try { formFiles.value = await fileApi.list('simple_contract', row.id) || [] } catch { /* ignore */ }
  } else {
    const f = Number(presetFloor || 1)
    const tpl = defaultTemplate.value
    const today = new Date()
    const pad = (n) => String(n).padStart(2, '0')
    const todayStr = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`
    Object.assign(form, {
      id: null,
      templateId: tpl?.id ?? null,
      floorNo: f,
      roomCode: '',
      contractNo: '',
      companyName: '',
      lesseeType: LESSEE_PERSONAL,
      lessorName: tpl?.defaultLessor || DEFAULT_LESSOR,
      lessorLegalRep: '',
      lessorPhone: '',
      creditCode: '',
      contactName: '',
      contactPhone: '',
      idCardNo: '',
      regAddress: '',
      propertyCertNo: '/',
      usagePurpose: tpl?.defaultUsage || DEFAULT_USAGE,
      rentArea: 50,
      startDate: todayStr,
      endDate: computeEndDate(todayStr, 12),
      monthlyRent: null,
      monthlyRentUpper: '',
      deposit: null,
      signDate: '',
      copies: 2,
      annualFee: 0,
      status: 1,
      remark: ''
    })
    addressTouched.value = false
    rentUpperTouched.value = false
    lesseeTypeTouched.value = false
    dialog.visible = true
    await fetchNextRoom(f)
  }
}

async function save(andExportWord = false) {
  if (!form.floorNo) return ElMessage.warning('请选择所属楼层')
  if (!form.roomCode?.trim()) return ElMessage.warning('请填写自编号房号')
  if (!form.companyName?.trim()) return ElMessage.warning('请填写承租人（乙方 / 注册公司名称）')
  dialog.saving = true
  try {
    const renderedContent = customBodyEnabled.value
      ? customBodyText.value
      : renderTemplatePlain(templateSourceText.value, liveVars.value)
    const payload = {
      ...form,
      annualFee: Number(form.monthlyRent || form.annualFee || 0),
      renderedContent
    }
    const saved = form.id
      ? await simpleContractApi.update(payload)
      : await simpleContractApi.add(payload)
    const savedId = saved?.id || form.id
    const pendingIds = (formFiles.value || []).filter((f) => f && f.id && !f.bizId).map((f) => f.id)
    if (savedId && pendingIds.length) {
      await fileApi.attachVerified('simple_contract', savedId, pendingIds)
    }
    if (andExportWord && savedId) {
      const resp = await simpleContractApi.exportDocx(savedId)
      downloadBlobResponse(resp, `${liveExportFilename.value}.docx`)
      ElMessage.success('合同已保存，Word 文档正在下载')
    } else {
      ElMessage.success('合同已保存')
    }
    dialog.visible = false
    await load()
  } finally {
    dialog.saving = false
  }
}

async function remove(row) {
  await simpleContractApi.remove(row.id)
  ElMessage.success('已删除')
  await load()
}

// 列表快捷预览/导出合同正文
const viewDocDlg = reactive({ visible: false, row: null })
const viewDocTpl = computed(() => findTemplateById(viewDocDlg.row?.templateId))
const viewDocVars = computed(() => buildSimpleContractVars(viewDocDlg.row || {}, viewDocTpl.value))
const viewDocSourceText = computed(() => {
  const row = viewDocDlg.row
  if (!row) return STANDARD_LEASE_TEMPLATE
  const tplSrc = viewDocTpl.value?.content || STANDARD_LEASE_TEMPLATE
  if (row.renderedContent && row.renderedContent.trim()) {
    const expected = renderTemplatePlain(tplSrc, viewDocVars.value)
    return expected.trim() === row.renderedContent.trim() ? tplSrc : row.renderedContent
  }
  return tplSrc
})
const viewDocFilename = computed(() => {
  const row = viewDocDlg.row
  const parts = ['租赁合同']
  if (row?.roomCode) parts.push(row.roomCode)
  if (row?.companyName) parts.push(row.companyName)
  return parts.join('_')
})

async function openContractPreview(row) {
  if (!templates.value.length) await loadTemplates()
  viewDocDlg.row = row
  viewDocDlg.visible = true
}

async function downloadRowWord(row) {
  exportingRowId.value = row.id
  try {
    const resp = await simpleContractApi.exportDocx(row.id)
    const parts = ['租赁合同', row.roomCode, row.companyName].filter(Boolean)
    downloadBlobResponse(resp, `${parts.join('_')}.docx`)
    ElMessage.success('Word 合同已下载')
  } catch {
    ElMessage.error('导出 Word 失败，请稍后重试')
  } finally {
    exportingRowId.value = null
  }
}

// 附件弹窗
const attachDialog = reactive({ visible: false, row: null })
const attachFiles = ref([])
const downloadingId = ref(null)

async function openAttachments(row) {
  attachDialog.row = row
  attachDialog.visible = true
  attachFiles.value = []
  try {
    attachFiles.value = await fileApi.list('simple_contract', row.id) || []
  } catch {
    ElMessage.error('附件加载失败')
  }
}
function onAttachClosed() {
  if (attachDialog.row) attachDialog.row.attachmentCount = attachFiles.value.length
  attachFiles.value = []
  attachDialog.row = null
}
async function downloadFile(file) {
  downloadingId.value = file.id
  try {
    await startFileDownload(file.id, file.originalName || file.name || '简易合同附件')
  } catch {
    ElMessage.error('下载失败')
  } finally {
    downloadingId.value = null
  }
}

onMounted(async () => {
  await Promise.all([load(), loadTemplates()])
})
</script>

<style scoped>
.summary-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); gap: 10px; margin-bottom: 12px; }
.summary-item { padding: 11px 14px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; display: flex; flex-direction: column; gap: 4px; background: var(--el-fill-color-blank); }
.summary-item span { font-size: 12px; color: var(--el-text-color-secondary); }
.summary-item strong { font-size: 18px; font-variant-numeric: tabular-nums; }
.summary-item.ok strong { color: var(--el-color-success); }

.floor-bar { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.floor-pill {
  display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px;
  border-radius: 999px; border: 1px solid var(--el-border-color); background: var(--el-fill-color-blank);
  color: var(--el-text-color-regular); font-size: 13px; cursor: pointer; transition: all .15s;
}
.floor-pill:hover { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.floor-pill.active { background: var(--el-color-primary); border-color: var(--el-color-primary); color: #fff; font-weight: 600; }
.pill-count { font-size: 11px; padding: 1px 6px; border-radius: 999px; background: rgba(0, 0, 0, .08); }
.floor-pill.active .pill-count { background: rgba(255, 255, 255, .24); }

.floor-board { display: flex; flex-direction: column; gap: 10px; margin-bottom: 14px; }
.floor-group { padding: 10px 14px; border: 1px solid var(--el-border-color-lighter); border-radius: 10px; background: var(--el-fill-color-blank); }
.floor-group__head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 8px; flex-wrap: wrap; }
.floor-group__title { display: flex; align-items: baseline; gap: 8px; }
.muted { font-size: 12px; color: var(--el-text-color-secondary); }
.room-wall { display: flex; flex-wrap: wrap; gap: 8px; }
.room-chip {
  display: inline-flex; align-items: center; gap: 6px; max-width: 240px;
  padding: 5px 10px; border-radius: 8px; border: 1px solid var(--el-border-color);
  background: var(--el-fill-color-lighter); cursor: pointer; font-size: 12px; transition: all .15s;
}
.room-chip:hover { transform: translateY(-1px); border-color: var(--el-color-primary); }
.room-chip.is-active { background: var(--el-color-success-light-9); border-color: var(--el-color-success-light-5); }
.room-chip.is-expired { background: var(--el-color-warning-light-9); border-color: var(--el-color-warning-light-5); }
.room-chip.is-closed { opacity: .68; }
.room-chip__code { font-weight: 700; color: var(--el-color-primary); flex-shrink: 0; }
.room-chip__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--el-text-color-primary); }
.room-chip__att { font-size: 11px; color: var(--el-color-success); flex-shrink: 0; }

.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar-tip { font-size: 12px; color: var(--el-text-color-secondary); }
.room-code { color: var(--el-color-primary); font-variant-numeric: tabular-nums; }
.lessee-cell { display: inline-flex; align-items: center; gap: 6px; }
.room-input-row { display: flex; gap: 6px; width: 100%; }
.attach-uploader { margin-top: 14px; }
.attach-downloads { margin-top: 12px; border-top: 1px solid var(--el-border-color-lighter); }
.attach-download { display: flex; align-items: center; gap: 10px; padding: 8px 0; }
.attach-name { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.workbench-grid {
  display: grid;
  grid-template-columns: 470px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.workbench-form-col {
  max-height: 75vh;
  overflow-y: auto;
  padding-right: 12px;
  border-right: 1px solid var(--el-border-color-lighter);
}
.sec-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-color-primary);
  margin: 4px 0 10px;
  padding-left: 8px;
  border-left: 3px solid var(--el-color-primary);
}
.quick-term-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.quick-term-tip {
  font-size: 11.5px;
  color: var(--el-text-color-secondary);
}
.workbench-preview-col {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  height: 75vh;
}
.preview-mode-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.mode-bar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.workbench-preview-stage {
  flex: 1;
  min-height: 0;
}
.workbench-custom-editor {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.custom-body-textarea :deep(textarea) {
  font-family: "SimSun", "Songti SC", "Microsoft YaHei", monospace;
  font-size: 13.5px;
  line-height: 1.7;
}
.dialog-footer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.footer-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.footer-btns {
  display: flex;
  align-items: center;
  gap: 8px;
}
.view-doc-box {
  height: 74vh;
  min-height: 460px;
}

@media (max-width: 1024px) {
  .workbench-grid {
    grid-template-columns: 1fr;
  }
  .workbench-form-col {
    max-height: none;
    padding-right: 0;
    border-right: none;
    border-bottom: 1px solid var(--el-border-color-lighter);
    padding-bottom: 12px;
  }
  .workbench-preview-col {
    height: 62vh;
  }
}
</style>
