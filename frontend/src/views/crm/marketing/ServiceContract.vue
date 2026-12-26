<template>
  <div class="page-container mkt-page">
    <div class="search-bar">
      <el-form :inline="true" :model="query">
        <el-form-item label="合同号/客户"><el-input v-model="query.keyword" clearable style="width: 180px" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 130px">
            <el-option v-for="(t, v) in ST" :key="v" :label="t" :value="Number(v)" />
          </el-select>
        </el-form-item>
        <el-form-item label="签约方式">
          <el-select v-model="query.signMode" placeholder="全部" clearable style="width: 120px">
            <el-option label="园区签" :value="1" /><el-option label="云仓直签" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>起草云仓服务合同</el-button>
        <span class="hint" style="margin-left: 8px">支持「园区主签」（客户与园区签，园区付云仓，支持免重签扩全国多仓）与「云仓直签」（客户推给租户后，租户直接与客户签约并上传合同备案生效）。</span>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="contractNo" label="合同号" width="170" />
        <el-table-column prop="customerName" label="客户" min-width="140" />
        <el-table-column label="签约" width="90"><template #default="{ row }">{{ SIGN[row.signMode] }}</template></el-table-column>
        <el-table-column label="服务" width="80"><template #default="{ row }">{{ SVC[row.serviceType] }}</template></el-table-column>
        <el-table-column label="承接云仓" width="150">
          <template #default="{ row }">
            <span v-if="row.warehouseName">{{ row.warehouseName }}</span>
            <el-tag v-else type="warning" size="small">待园区指定云仓</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="grade" label="评级" width="60" align="center" />
        <el-table-column label="签约职级标准" width="165" align="center">
          <template #default="{ row }">
            <el-tooltip v-if="row.partnerPositionSnapshot" content="升级前合同永久锁定签约时职级与分润标准不变，升级后新签合同按新标准执行" placement="top">
              <el-tag size="small" type="info">
                {{ row.partnerPositionSnapshot }}<span v-if="row.commissionRateSnapshot != null"> · {{ row.commissionRateSnapshot }}%</span>
              </el-tag>
            </el-tooltip>
            <span v-else class="hint">—</span>
          </template>
        </el-table-column>
        <el-table-column label="期限" width="200"><template #default="{ row }">{{ row.startDate || '-' }} ~ {{ row.endDate || '-' }}</template></el-table-column>
        <el-table-column label="保证金(元)" width="150" align="right">
          <template #default="{ row }">
            <span>{{ money(row.deposit) }}</span>
            <el-tag v-if="Number(row.deposit || 0) > 0 && row.depositPaid" type="success" size="small" style="margin-left: 6px">已收缴</el-tag>
            <el-tag v-else-if="Number(row.deposit || 0) > 0 && row.depositBeforeEffect && row.status === 3" type="warning" size="small" style="margin-left: 6px">待收缴</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }"><el-tag :type="stType(row.status)">{{ ST[row.status] }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="contractVersion" label="版本" width="60" align="center" />
        <el-table-column label="操作" width="380" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button v-if="row.signMode === 1 && row.status <= 6" link type="primary" @click="openAssignWh(row)">{{ row.warehouseId ? '更换云仓' : '指定云仓' }}</el-button>
            <template v-if="row.status === 1">
              <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
              <el-button link type="success" @click="act(row, 'submit', '已提交审核')">提交</el-button>

            </template>
            <template v-else-if="row.status === 2">
              <el-button link type="success" @click="auditPass(row)">{{ row.signMode === 2 ? '审核通过并备案生效' : '审核通过' }}</el-button>
              <el-button link type="danger" @click="auditReject(row)">驳回</el-button>
            </template>
            <template v-else-if="row.status === 3">
              <el-button v-if="row.depositBeforeEffect && !row.depositPaid" link type="warning" @click="openConfirmDeposit(row)">确认收缴保证金</el-button>
              <el-button link type="success" @click="signOffline(row)">上传签署件 → 生效</el-button>
              <el-button link type="danger" @click="reasonAct(row, 'void', '作废合同')">作废</el-button>
            </template>
            <template v-else-if="row.status === 4">
              <el-button v-if="expansionEnabled && row.signMode === 1" link @click="openExpansion(row)">追加分仓</el-button>
              <el-button link type="success" @click="act(row, 'perform', '已进入履约')">开始履约</el-button>
              <el-button link type="danger" @click="reasonAct(row, 'terminate', '终止合同')">终止</el-button>
            </template>
            <template v-else-if="row.status === 5">
              <el-button v-if="expansionEnabled && row.signMode === 1" link @click="openExpansion(row)">追加分仓</el-button>
              <el-button link type="primary" @click="reasonAct(row, 'amend', '发起变更')">变更</el-button>
              <el-button link type="danger" @click="reasonAct(row, 'terminate', '终止合同')">终止</el-button>
            </template>
            <template v-else-if="row.status === 6">
              <el-button link type="primary" @click="openAmend(row)">填写变更条款</el-button>
              <el-button link type="warning" @click="reasonAct(row, 'amendCancel', '取消变更')">取消变更</el-button>
            </template>
            <el-button v-else-if="row.status === 7" link type="success" @click="renew(row)">续签</el-button>
            <el-button v-else-if="row.status === 8 && canDelete" link type="danger" @click="openDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" @change="load" />
    </div>

    <el-dialog v-model="removal.visible" title="删除已终止合同" width="520px" :close-on-click-modal="!removal.busy" :close-on-press-escape="!removal.busy" :show-close="!removal.busy">
      <p>{{ removal.row?.contractNo }} · {{ removal.row?.customerName }}</p>
      <el-alert title="删除后从合同列表移除，原始档案和操作记录保留。有账单、业务订单或未作废绩效的合同不能删除。" type="warning" :closable="false" />
      <el-form label-position="top"><el-form-item label="删除原因" required><el-input v-model="removal.reason" type="textarea" :rows="3" maxlength="500" show-word-limit :disabled="removal.busy" /></el-form-item></el-form>
      <el-alert v-if="removal.error" :title="removal.error" type="error" :closable="false" />
      <template #footer><el-button :disabled="removal.busy" @click="removal.visible=false">取消</el-button><el-button type="danger" :loading="removal.busy" @click="submitDelete">确认删除</el-button></template>
    </el-dialog>
    <!-- 起草 / 编辑 -->
    <el-dialog v-model="dialog.visible" :title="dialog.title" width="680px" :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving">
      <el-alert v-if="dialog.amending" title="提交已签署的变更条款后，系统按生效日期记录新版本。原签约主体、计费模式、起始日和保证金保持不变。" type="info" :closable="false" show-icon class="amend-notice" />
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="客户" prop="customerId"><el-select v-model="form.customerId" filterable remote :remote-method="searchCustomers" :loading="customersLoading" :disabled="!!form.id" placeholder="搜索有效客户（可先签园区总控主合同）" @change="selectCustomer"><el-option v-for="c in customers" :key="c.id" :value="c.id" :label="c.assignedWarehouseName ? `${c.name}（已选：${c.assignedWarehouseName}）` : `${c.name}（待园区指定云仓）`" /></el-select></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="签约方式" prop="signMode">
            <el-select v-model="form.signMode" :disabled="!!form.id || dialog.amending" style="width: 100%" placeholder="选择签约方式">
              <el-option label="园区主签（客户 ↔ 园区，园区付云仓）" :value="1" />
              <el-option label="云仓直签（推给租户后，租户直接与客户签约）" :value="2" />
            </el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="承接云仓" prop="warehouseId" :required="form.signMode === 2">
            <el-select v-model="form.warehouseId" :disabled="dialog.amending" clearable filterable style="width: 100%" :placeholder="form.signMode === 2 ? '必选：云仓直签须指定签约承接云仓' : '选填：可先与园区主签，签约后再指定云仓'">
              <el-option v-for="w in warehouses" :key="w.id" :label="`${w.code} ${w.name}`" :value="w.id" />
            </el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="服务类型">
            <el-select v-model="form.serviceType" :disabled="dialog.amending" style="width: 100%"><el-option v-for="(t, v) in SVC" :key="v" :label="t" :value="Number(v)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="计费模式">
            <el-select v-model="form.feeModel" :disabled="dialog.amending" style="width: 100%"><el-option v-for="(t, v) in FEE" :key="v" :label="t" :value="Number(v)" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="模板">
            <el-select v-model="form.templateId" :disabled="dialog.amending" style="width: 100%" clearable><el-option v-for="t in templates" :key="t.id" :label="`${t.name} v${t.tplVersion}`" :value="t.id" /></el-select>
          </el-form-item></el-col>
          <el-col :span="12"><el-form-item label="起始日"><el-date-picker v-model="form.startDate" :disabled="dialog.amending" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="结束日"><el-date-picker v-model="form.endDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="保证金"><el-input-number v-model="form.deposit" :disabled="dialog.amending" :min="0" :precision="2" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="付款周期">
            <el-select v-model="form.payCycle" style="width: 100%"><el-option label="周" :value="1" /><el-option label="半月" :value="2" /><el-option label="月" :value="3" /></el-select>
          </el-form-item></el-col>
          <el-col v-if="dialog.amending" :span="24"><el-form-item label="变更生效日" required><div><el-date-picker v-model="effectiveDate" type="date" value-format="YYYY-MM-DD" placeholder="选择变更生效日期" /><div class="hint">不得早于今天。仓租或包月须选择按原合同起始日计算的下一个未出账月周期起日，以后台校验为准。</div></div></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="单价表">
            <div><div v-for="(label,key) in PRICE" :key="key" class="price-row"><span>{{ label }}（元）</span><el-input-number v-model="prices[key]" :min="0" :max="99999999" :precision="2" placeholder="未约定" /></div><div class="hint">填写客户实际合同单价，至少一项大于零。请勿将云仓成本费率填入此处。</div></div>
          </el-form-item></el-col>
          <el-col :span="24"><el-form-item :label="dialog.amending ? '变更签署件' : '签署附件'" :required="dialog.amending"><WarehouseAttachments v-model="attachments" :warehouse-id="form.warehouseId" @busy="uploading=$event" /></el-form-item></el-col><el-col :span="24"><el-form-item label="备注"><el-input v-model="form.remark" type="textarea" maxlength="500" show-word-limit /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="uploading" @click="submit">{{ dialog.amending ? '提交变更' : '保存' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="assignWh.visible" :title="`${assignWh.row?.warehouseId ? '更换' : '指定'}承接作业云仓 · ${assignWh.row?.contractNo || ''}`" width="480px">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 12px"
        title="平台总控架构：客户与园区签《总控主合同》后，园区可随时指定或调整受托作业云仓（免重签主合同）；若需一单多仓请同步使用「追加分仓」。" />
      <el-form label-width="95px" size="small">
        <el-form-item label="承接云仓" required>
          <el-select v-model="assignWh.warehouseId" filterable style="width: 100%" placeholder="选择已启用 S/A 级云仓">
            <el-option v-for="w in warehouses" :key="w.id" :label="`${w.code || ''} ${w.name}`" :value="w.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="调度说明">
          <el-input v-model="assignWh.reason" placeholder="例如：主合同生效后指定华南优选仓履约" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="assignWh.visible = false">取消</el-button>
        <el-button type="primary" :loading="assignWh.busy" @click="submitAssignWh">确认指定</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="signing.visible" title="上传签署件并生效" width="560px"><p>{{ signing.row?.contractNo }} · {{ signing.row?.customerName }}</p><WarehouseAttachments v-model="signing.files" :warehouse-id="signing.row?.warehouseId" @busy="uploading=$event" /><template #footer><el-button @click="signing.visible=false">取消</el-button><el-button type="primary" :loading="saving" :disabled="uploading || !signing.files.length" @click="confirmSign">确认签署并生效</el-button></template></el-dialog>
    <!-- 确认收缴保证金（合同界面独立完成，不关联物业财务账单） -->
    <el-dialog v-model="depositDlg.visible" title="确认收缴合同保证金" width="480px" :close-on-click-modal="!depositDlg.busy">
      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 14px"
        title="合同保证金在本页面直接收缴确认，不再生成财务账单；确认收齐后即可上传签署件生效。" />
      <el-form label-width="110px">
        <el-form-item label="合同编号"><span>{{ depositDlg.row?.contractNo }} · {{ depositDlg.row?.customerName }}</span></el-form-item>
        <el-form-item label="约定保证金"><b>¥{{ money(depositDlg.row?.deposit) }}</b></el-form-item>
        <el-form-item label="实收金额(元)" required>
          <el-input-number v-model="depositDlg.paidAmount" :min="0" :precision="2" style="width: 100%" :disabled="depositDlg.busy" />
        </el-form-item>
        <el-form-item label="收缴备注">
          <el-input v-model="depositDlg.remark" placeholder="选填：收款账户、流水号或收据说明" maxlength="255" :disabled="depositDlg.busy" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="depositDlg.busy" @click="depositDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="depositDlg.busy" @click="submitConfirmDeposit">确认已收缴</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="expansion.visible" title="追加分仓" width="520px">
      <el-form label-width="110px">
        <el-form-item label="分仓和驻仓专员">
          <el-select v-model="expansion.selected" filterable :loading="expansion.loading" placeholder="请选择符合准入要求的云仓">
            <el-option v-for="(option, index) in expansion.options" :key="index" :value="index" :label="option.warehouseName + ' · ' + option.p0Name" />
          </el-select>
        </el-form-item>
        <el-form-item label="标准价（元/票）"><el-input v-model.trim="expansion.stdPrice" /></el-form-item>
        <el-form-item label="成交价（元/票）"><el-input v-model.trim="expansion.dealPrice" /></el-form-item>
        <el-form-item label="锁定溢价差额">
          <div class="fixed-delta-box" data-testid="expansion-fixed-delta">
            <b>{{ expansionFixedDelta != null ? `¥${expansionFixedDelta} / 票` : '输入标准价与成交价后自动锁定' }}</b>
            <span class="hint" style="margin-left: 8px">fixed_delta = max(0, 成交价 - 标准价)</span>
            <el-tag v-if="expansionDiscounted" size="small" type="warning" style="margin-left: 8px">折价分仓 · 需仓主审批</el-tag>
          </div>
        </el-form-item>
        <el-form-item label="备案底价（元/票）"><el-input v-model.trim="expansion.whCostFloor" /></el-form-item>
      </el-form>
      <template #footer><el-button type="primary" :disabled="expansion.selected === null" :loading="expansion.saving" @click="submitExpansion">提交分仓</el-button></template>
    </el-dialog>
    <!-- 详情 -->
    <el-drawer v-model="detail.visible" :title="detail.row?.contractNo" size="640px">
      <el-tabs v-if="detail.row">
        <el-tab-pane label="条款">
          <el-descriptions :column="2" border>
            <el-descriptions-item label="客户">{{ detail.row.customerName || detail.row.customerId }}</el-descriptions-item>
            <el-descriptions-item label="签约方式">{{ SIGN[detail.row.signMode] }}</el-descriptions-item>
            <el-descriptions-item label="承接云仓">{{ detail.row.warehouseName || detail.row.warehouseId || '-' }}</el-descriptions-item>
            <el-descriptions-item label="成交伙伴">{{ detail.row.partnerId ? '#' + detail.row.partnerId : '—' }}</el-descriptions-item>
            <el-descriptions-item label="评级">{{ detail.row.grade || '-' }}</el-descriptions-item>
            <el-descriptions-item label="状态">{{ ST[detail.row.status] }}</el-descriptions-item>
            <el-descriptions-item label="合同保证金">
              ¥{{ money(detail.row.deposit) }}
              <el-tag v-if="Number(detail.row.deposit || 0) > 0 && detail.row.depositPaid" type="success" size="small" style="margin-left: 6px">已收缴</el-tag>
              <el-tag v-else-if="Number(detail.row.deposit || 0) > 0" type="warning" size="small" style="margin-left: 6px">待收缴</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="保证金收缴记录">
              {{ detail.row.depositPaidAt ? `¥${money(detail.row.depositPaidAmount)} · ${detail.row.depositConfirmedBy || '-'} · ${detail.row.depositPaidAt}` : '未收缴确认' }}
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.row.depositConfirmRemark" label="保证金备注" :span="2">{{ detail.row.depositConfirmRemark }}</el-descriptions-item>
            <el-descriptions-item label="期限" :span="2">{{ detail.row.startDate }} ~ {{ detail.row.endDate }}</el-descriptions-item>
            <el-descriptions-item label="单价表" :span="2">{{ formatPrices(detail.row.priceTable) }}</el-descriptions-item><el-descriptions-item label="签署附件" :span="2"><WarehouseAttachments :model-value="parseFiles(detail.row.files)" readonly /></el-descriptions-item>
            <el-descriptions-item label="生效时间">{{ detail.row.effectiveAt || '-' }}</el-descriptions-item>
            <el-descriptions-item label="签署">{{ detail.row.signedAt || '-' }}</el-descriptions-item>
            <el-descriptions-item label="审核意见" :span="2">{{ detail.row.auditReason || '-' }}</el-descriptions-item>
            <el-descriptions-item label="终止原因" :span="2">{{ detail.row.terminateReason || '-' }}</el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>
        <el-tab-pane label="版本">
          <el-table :data="detail.versions" size="small" border>
            <el-table-column prop="verNo" label="版本" width="70" />
            <el-table-column prop="changeNote" label="说明" />
            <el-table-column prop="changedBy" label="操作人" width="100" />
            <el-table-column prop="createTime" label="时间" width="160" />
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="标准快照与红线闸">
          <div style="margin-bottom:10px;display:flex;gap:8px;justify-content:flex-end">
            <el-button size="small" @click="syncStdSnap">同步标准核价双快照</el-button>
            <el-button
              v-if="canAuditContract && detail.stdSnap?.redlineFlags?.length && !detail.stdSnap?.redlineApproved"
              size="small"
              type="warning"
              @click="approveRedline"
            >
              负责人特批放行非标红线
            </el-button>
          </div>
          <el-descriptions v-if="detail.stdSnap?.contractId" :column="2" border>
            <el-descriptions-item label="绑定云仓价卡快照">
              {{ detail.stdSnap.rateCardVersion ? 'v' + detail.stdSnap.rateCardVersion + '（签约永久锁定）' : '未绑定' }}
            </el-descriptions-item>
            <el-descriptions-item label="报价表模式">
              {{ detail.stdSnap.quoteMode === 'KA_BUNDLE' ? '模式B · KA爆品套组一口价' : '模式A · 标准通达配重量段' }}
            </el-descriptions-item>
            <el-descriptions-item label="账期与强制资金费率">
              {{ detail.stdSnap.creditDays ? `月结 ${detail.stdSnap.creditDays} 天（+${(Number(detail.stdSnap.creditFeeRate || 0) * 100).toFixed(0)}%）` : '标准预付 7 天（负数停单）' }}
            </el-descriptions-item>
            <el-descriptions-item label="最低单票净毛利">
              <span v-if="detail.stdSnap.minNetMargin != null" :style="{ color: Number(detail.stdSnap.minNetMargin) < 0 ? '#dc2626' : '#16a34a', fontWeight: 700 }">
                {{ detail.stdSnap.minNetMargin }} 元/单
              </span>
              <span v-else>标准正毛利</span>
            </el-descriptions-item>
            <el-descriptions-item label="五道非标红线扫描" :span="2">
              <template v-if="detail.stdSnap.redlineFlags?.length">
                <el-tag v-for="f in detail.stdSnap.redlineFlags" :key="f" type="danger" size="small" style="margin-right:6px">{{ f }}</el-tag>
                <el-tag :type="detail.stdSnap.redlineApproved ? 'success' : 'warning'" size="small">
                  {{ detail.stdSnap.redlineApproved ? `已特批放行（${detail.stdSnap.redlineApprover}）` : '待负责人对冲特批（已锁章）' }}
                </el-tag>
              </template>
              <el-tag v-else type="success" size="small">无非标红线偏离 · 标准合同直接流转</el-tag>
            </el-descriptions-item>
            <el-descriptions-item v-if="detail.stdSnap.redlineApprovalNote" label="风控对冲核验说明" :span="2">
              {{ detail.stdSnap.redlineApprovalNote }}
            </el-descriptions-item>
          </el-descriptions>
          <p v-else class="hint">尚未绑定 STD-01/04 标准双快照，可点击右上「同步标准核价双快照」冻结当前价卡与报价。</p>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted, computed } from 'vue'
import { useRoute } from 'vue-router'
import { hasPermission } from '@/utils/permission'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mktContractApi, mktWarehouseApi, mktTemplateApi, mktCustomerApi } from '@/api/marketing'
import { marketingV3Api } from '@/api/marketingV3'
const expansionEnabled = ref(false)
const expansion = reactive({ visible: false, loading: false, saving: false, contractId: null, selected: null,
  options: [], stdPrice: '', dealPrice: '', whCostFloor: '' })
const expansionFixedDelta = computed(() => {
  const std = Number(expansion.stdPrice)
  const deal = Number(expansion.dealPrice)
  if (!expansion.stdPrice || !expansion.dealPrice || !Number.isFinite(std) || !Number.isFinite(deal) || std <= 0 || deal <= 0) return null
  return Math.max(0, deal - std).toFixed(4)
})
const expansionDiscounted = computed(() => {
  const std = Number(expansion.stdPrice)
  const deal = Number(expansion.dealPrice)
  return Boolean(expansion.stdPrice && expansion.dealPrice && Number.isFinite(std) && Number.isFinite(deal) && deal > 0 && std > 0 && deal < std)
})
onMounted(async () => {
  try { expansionEnabled.value = (await marketingV3Api.expansionEnabled()) === true } catch { expansionEnabled.value = false }
})
async function openExpansion(row) {
  Object.assign(expansion, { visible: true, loading: true, contractId: row.id, selected: null,
    options: [], stdPrice: '', dealPrice: '', whCostFloor: '' })
  try {
    const options = await marketingV3Api.expansionOptions(row.id)
    if (expansion.contractId === row.id) expansion.options = options
  } finally { if (expansion.contractId === row.id) expansion.loading = false }
}
async function submitExpansion() {
  const option = expansion.options[expansion.selected]
  if (!option || expansion.saving) return
  const { contractId, stdPrice, dealPrice, whCostFloor } = expansion
  if (![stdPrice, dealPrice, whCostFloor].every(value => /^\d+(\.\d{1,4})?$/.test(value) && Number(value) > 0))
    return ElMessage.error('请填写正数价格，最多保留四位小数')
  expansion.saving = true
  try {
    const result = await marketingV3Api.addSubWarehouse({ contractId, warehouseId: option.warehouseId, p0PromoterId: option.p0PromoterId, stdPrice, dealPrice, whCostFloor })
    if (result.status === 'ACTIVE') ElMessage.success('分仓已启用')
    else if (result.status === 'PENDING_WH_OWNER_75PCT') ElMessage.success('已提交，待仓主审批')
    else if (result.status === 'REJECTED') ElMessage.warning('该申请已被仓主拒绝，分仓未启用')
    else ElMessage.warning('请核实分仓状态')
    if (expansion.contractId === contractId) expansion.visible = false
  } finally { expansion.saving = false }
}
import { quoteApi } from '@/api/warehouseQuotes'
import { money } from '@/utils/format'
import WarehouseAttachments from '@/components/WarehouseAttachments.vue'

const ST = { 1: '草稿', 2: '待审核', 3: '待客户签', 4: '已生效', 5: '履约中', 6: '变更中', 7: '到期', 8: '终止', 9: '作废' }
const SIGN = { 1: '园区签', 2: '云仓直签' }
const SVC = { 1: '仓储', 2: '代发', 3: '仓配' }
const FEE = { 1: '仓租', 2: '单票', 3: '按件', 4: '包月' }
const stType = (s) => ({ 1: 'info', 2: 'warning', 3: 'warning', 4: 'success', 5: 'primary', 6: 'warning', 7: 'info', 8: 'danger', 9: 'danger' }[s] || 'info')

const loading = ref(false), saving = ref(false), uploading = ref(false), customersLoading = ref(false)
const customers = ref([]), attachments = ref([])
const prices = reactive({storage:undefined,perOrder:undefined,perItem:undefined,monthly:undefined})
const PRICE = {storage:'仓储',perOrder:'每票',perItem:'每件',monthly:'包月'}
function parseFiles(raw){try{return JSON.parse(raw||'[]').map(f=>typeof f==='number'?{id:f,name:'附件 '+f}:f).filter(f=>f.id)}catch{return []}}
function formatPrices(raw){try{return Object.entries(JSON.parse(raw||'{}')).map(([k,v])=>(PRICE[k]||k)+' '+money(v)+'元').join('，')||'未设置'}catch{return '未设置'}}
async function searchCustomers(keyword=''){customersLoading.value=true;try{const data=await mktCustomerApi.page({pageNo:1,pageSize:100,keyword});customers.value=(data.records||[]).filter(c=>c.status!==3)}finally{customersLoading.value=false}}
function selectCustomer(id){const c=customers.value.find(c=>c.id===id);form.warehouseId=c?.assignedWarehouseId || null;form.signMode=c?.signMode===2?2:1}
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', status: null, signMode: null })
const warehouses = ref([])
const templates = ref([])

const canDelete = computed(() => hasPermission('ROLE_admin'))
const canAuditContract = computed(() => hasPermission('crm:marketing:contract:audit'))
const removal = reactive({ visible: false, row: null, reason: '', error: '', busy: false })
function openDelete(row) {
  if (!canDelete.value || row.status !== 8 || removal.busy) return
  Object.assign(removal, { visible: true, row, reason: '', error: '' })
}
async function submitDelete() {
  if (!canDelete.value || removal.busy || removal.row?.status !== 8) return
  const reason = removal.reason.trim()
  if (!reason || reason.length > 500) { removal.error = '删除原因必填且不能超过500字'; return }
  removal.busy = true; removal.error = ''
  try {
    await mktContractApi.remove(removal.row.id, { reason })
    removal.visible = false
    if (detail.row?.id === removal.row.id) detail.visible = false
    ElMessage.success('合同已删除，原始档案及操作记录已保留')
    if (list.value.length === 1 && query.pageNo > 1) query.pageNo--
    await load()
  } catch (error) { removal.error = error?.message || '删除失败，请重试' }
  finally { removal.busy = false }
}

async function load() {
  loading.value = true
  try {
    const res = await mktContractApi.page(query)
    list.value = res.records; total.value = res.total
  } finally { loading.value = false }
}
function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '', status: null, signMode: null }); load() }

const formRef = ref()
const dialog = reactive({ visible: false, title: '', amending: false })
const effectiveDate = ref('')
function today() { const d=new Date();return `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}` }
const emptyForm = () => ({ id: null, customerId: null, signMode: 1, warehouseId: null, serviceType: 2, feeModel: 2, templateId: null, startDate: null, endDate: null, deposit: 0, payCycle: 3, priceTable: '{}', files:'[]', remark: '' })
const form = reactive(emptyForm())
// 行数据里还带 customerName/status 等只读字段,只拷表单里有的键,避免它们跟着 PUT 回去
const pickForm = (row) => Object.fromEntries(Object.entries(row).filter(([k]) => k in form))
const rules = {
  customerId: [{ required: true, message: '请选择客户', trigger: 'change' }]
}
const assignWh = reactive({ visible: false, row: null, warehouseId: null, reason: '', busy: false })
async function openAssignWh(row) {
  if (!warehouses.value.length) warehouses.value = await mktWarehouseApi.online()
  Object.assign(assignWh, { visible: true, row, warehouseId: row.warehouseId || null, reason: '', busy: false })
}
async function submitAssignWh() {
  if (!assignWh.warehouseId) return ElMessage.warning('请选择目标承接云仓')
  assignWh.busy = true
  try {
    await mktContractApi.assignWarehouse(assignWh.row.id, { warehouseId: assignWh.warehouseId, reason: assignWh.reason })
    ElMessage.success('已为园区主合同指定承接云仓并同步解锁客户履约')
    assignWh.visible = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '指定云仓失败')
  } finally {
    assignWh.busy = false
  }
}
async function openDialog(row) {
  if (row && row.status !== 1) return ElMessage.warning('仅草稿可以编辑，请使用合同变更流程')
  dialog.amending = false
  if (!warehouses.value.length) warehouses.value = await mktWarehouseApi.online()
  if (!templates.value.length) { try { templates.value = await mktTemplateApi.list() } catch (e) { /* 可为空 */ } }
  dialog.visible = true
  dialog.title = row ? `编辑 ${row.contractNo}` : '起草云仓服务合同'
  Object.assign(form, emptyForm(), row ? pickForm(row) : {})
  attachments.value=parseFiles(form.files);let p={};try{p=JSON.parse(form.priceTable||'{}')}catch{}
  Object.keys(prices).forEach(k=>prices[k]=p[k])
  await searchCustomers();if(row&&!customers.value.some(c=>c.id===row.customerId))customers.value.push({id:row.customerId,name:row.customerName})
}
async function openAmend(row) {
  if (saving.value || row.status !== 6) return
  const current = await mktContractApi.get(row.id)
  if (current.status !== 6) return ElMessage.warning('合同状态已变化，请刷新后重试')
  Object.assign(form, emptyForm(), pickForm(current))
  if (!customers.value.some(c => c.id === current.customerId)) customers.value.push({id:current.customerId,name:current.customerName || `客户 #${current.customerId}`})
  if (!warehouses.value.some(w => w.id === current.warehouseId)) warehouses.value.push({id:current.warehouseId,code:'',name:current.warehouseName || `云仓 #${current.warehouseId}`})
  let p={};try { p=JSON.parse(current.priceTable || '{}') } catch {}
  Object.keys(prices).forEach(k => prices[k]=p[k])
  attachments.value=[]
  effectiveDate.value=[1,4].includes(current.feeModel) ? '' : today()
  dialog.amending=true;dialog.title=`变更 ${current.contractNo}`;dialog.visible=true
}
async function submit() {
  if(saving.value||uploading.value)return
  if(!await formRef.value.validate().catch(()=>false))return
  if(form.signMode===2 && !form.warehouseId) return ElMessage.error('云仓直签必须选择承接云仓')
  if(!form.startDate||!form.endDate||form.endDate<=form.startDate)return ElMessage.error('请填写正确的合同起止日期')
  const terms=Object.fromEntries(Object.entries(prices).filter(([,v])=>v!=null));if(!Object.values(terms).some(v=>v>0))return ElMessage.error('请填写至少一项真实正单价')
  if(dialog.amending) {
    if(!effectiveDate.value || effectiveDate.value<today() || effectiveDate.value>form.endDate) return ElMessage.error('变更生效日须在今天及以后，且不晚于合同结束日')
    if(!attachments.value.length) return ElMessage.error('请上传已签署的变更附件')
  }
  form.priceTable=JSON.stringify(terms);form.files=JSON.stringify(attachments.value)
  saving.value=true
  try {
    if(dialog.amending) await mktContractApi.amendDone(form.id,{priceTable:form.priceTable,endDate:form.endDate,payCycle:form.payCycle,files:form.files,remark:form.remark,effectiveDate:effectiveDate.value})
    else if(form.id) await mktContractApi.update(form)
    else await mktContractApi.create(form)
    ElMessage.success(dialog.amending ? '变更已提交，新条款按生效日期执行' : '已保存');dialog.visible=false;await load()
  } finally { saving.value=false }
}

async function act(row, fn, okMsg) { await mktContractApi[fn](row.id); ElMessage.success(okMsg); load() }
async function reasonAct(row, fn, title) {
  try {
    const { value } = await ElMessageBox.prompt('请填写原因(写入审计)', title, { inputPattern: /\S+/, inputErrorMessage: '原因必填' })
    await mktContractApi[fn](row.id, { reason: value.trim(), changeNote: value.trim() }); ElMessage.success('已处理'); load()
  } catch(e) { if(e !== 'cancel' && e !== 'close') throw e }
}
async function auditPass(row) { await mktContractApi.audit(row.id, { pass: true }); ElMessage.success(row.signMode === 2 ? '直签合同已审核通过并备案生效' : '已通过,待客户签'); load() }
async function auditReject(row) {
  const { value } = await ElMessageBox.prompt('驳回原因', '驳回', { inputPattern: /\S+/, inputErrorMessage: '原因必填' })
  await mktContractApi.audit(row.id, { pass: false, reason: value }); ElMessage.success('已驳回'); load()
}
const signing = reactive({visible:false,row:null,files:[]})
function signOffline(row){signing.row=row;signing.files=parseFiles(row.files);signing.visible=true}
async function confirmSign(){if(saving.value||!signing.files.length)return;saving.value=true;try{await mktContractApi.signOffline(signing.row.id,{files:JSON.stringify(signing.files)});ElMessage.success('合同已生效');signing.visible=false;await load()}finally{saving.value=false}}

const depositDlg = reactive({ visible: false, row: null, paidAmount: 0, remark: '', busy: false })
function openConfirmDeposit(row) {
  Object.assign(depositDlg, { visible: true, row, paidAmount: Number(row?.deposit || 0), remark: '', busy: false })
}
async function submitConfirmDeposit() {
  if (depositDlg.busy || !depositDlg.row) return
  const expected = Number(depositDlg.row.deposit || 0)
  if (Number(depositDlg.paidAmount || 0) < expected) {
    return ElMessage.warning(`实收保证金不能低于合同约定保证金 ¥${money(expected)}`)
  }
  depositDlg.busy = true
  try {
    await mktContractApi.confirmDeposit(depositDlg.row.id, {
      paidAmount: depositDlg.paidAmount,
      remark: depositDlg.remark.trim()
    })
    ElMessage.success('保证金已确认收缴，现在可上传签署件生效')
    depositDlg.visible = false
    await load()
  } finally {
    depositDlg.busy = false
  }
}

async function renew(row) {
  const { value: start } = await ElMessageBox.prompt('新起始日 YYYY-MM-DD', '续签', { inputPattern: /^\d{4}-\d{2}-\d{2}$/, inputErrorMessage: '格式 YYYY-MM-DD' })
  const { value: end } = await ElMessageBox.prompt('新结束日 YYYY-MM-DD', '续签', { inputPattern: /^\d{4}-\d{2}-\d{2}$/, inputErrorMessage: '格式 YYYY-MM-DD' })
  await mktContractApi.renew(row.id, { startDate: start, endDate: end }); ElMessage.success('已续签'); load()
}

const detail = reactive({ visible: false, row: null, versions: [], stdSnap: null })
async function openDetail(row) {
  const [c, vers, snap] = await Promise.all([
    mktContractApi.get(row.id),
    mktContractApi.versions(row.id),
    quoteApi.contractSnapshot(row.id).catch(() => null)
  ])
  detail.row = c
  detail.versions = vers
  detail.stdSnap = snap
  detail.visible = true
}
async function syncStdSnap() {
  if (!detail.row?.id) return
  detail.stdSnap = await quoteApi.syncContractSnapshot(detail.row.id)
  ElMessage.success('已冻结最新云仓价卡与报价精算双快照')
}
async function approveRedline() {
  if (!detail.row?.id) return
  const { value } = await ElMessageBox.prompt(
    '请填写已落实的风控对冲措施（不少于6字，如：已收2个月保证金并取得花都仓背靠背锁价承诺函）',
    '园区负责人非标红线特批',
    { inputPattern: /.{6,}/, inputErrorMessage: '请详细填写不少于6字的对冲核验说明' }
  )
  detail.stdSnap = await quoteApi.approveContractRedlines(detail.row.id, value.trim())
  ElMessage.success('已完成非标红线特批记录')
}

const route = useRoute()
onMounted(async () => {
  await load()
  const qCid = Number(route?.query?.customerId)
  if (Number.isFinite(qCid) && qCid > 0 && mktWarehouseApi?.online && mktCustomerApi?.page) {
    await openDialog()
    const qName = String(route?.query?.customerName || `公海客户 #${qCid}`)
    if (!customers.value.some(c => Number(c.id) === qCid)) {
      customers.value.unshift({ id: qCid, name: qName })
    }
    form.customerId = qCid
    selectCustomer(qCid)
    const qWid = Number(route?.query?.warehouseId)
    if (Number.isFinite(qWid) && qWid > 0) form.warehouseId = qWid
    if (!form.signMode) form.signMode = 1
  }
})
</script>

<style scoped>
.amend-notice{margin-bottom:16px}
.price-row{display:flex;align-items:center;gap:16px;margin-bottom:8px}.price-row span{min-width:90px}
.pager { margin-top: 16px; justify-content: flex-end; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.4; margin-top: 4px; }
</style>
