<template>
  <div class="lease-summary-detail">
    <div class="detail-head">
      <el-button @click="$emit('back')"><el-icon><ArrowLeft /></el-icon>返回年月表</el-button>
      <h3>{{ monthLabel }} · 租金与物业管理费缴费汇总</h3>
      <el-tag v-if="period" :type="locked ? 'success' : 'info'">{{ locked ? '已确认出账' : '草稿' }}</el-tag>
      <span v-if="period?.generatedTime" class="gen-time">通知单生成于 {{ period.generatedTime }}</span>
    </div>

    <el-alert v-if="period?.noticeStale && !locked" type="warning" show-icon :closable="false" style="margin-bottom: 10px"
              title="生成通知单之后，合同参数、收取单位或减免系数又有改动，下面的通知单是旧的。请重新生成后再核对、确认出账。">
      <el-button type="warning" size="small" :loading="generating" @click="generate">立即重新生成</el-button>
    </el-alert>

    <NoticeBatchAiUpload v-if="period" :period-id="period.id" :notices="notices" mode="lease" @matched="load" />

    <!-- 收取单位分开提示卡片 -->
    <div v-if="period" class="payee-bar">
      <div class="payee-card rent">
        <div class="payee-head">
          <el-tag type="primary" size="small">租金收取单位</el-tag>
          <strong>{{ period.rentPayeeName || '未设置（点下方「收取单位与抬头」配置）' }}</strong>
        </div>
        <div class="payee-acc">{{ period.rentPaymentAccount || '未填写租金收款账户/方式' }}</div>
      </div>
      <div class="payee-card property">
        <div class="payee-head">
          <el-tag type="success" size="small">物业管理费收取单位</el-tag>
          <strong>{{ period.propertyPayeeName || '未设置（点下方「收取单位与抬头」配置）' }}</strong>
        </div>
        <div class="payee-acc">{{ period.propertyPaymentAccount || '未填写物业管理费收款账户/方式' }}</div>
      </div>
    </div>

    <div v-if="period" class="summary-grid">
      <div class="summary-item"><span>租金通知单</span><strong>{{ rentNotices.length }} 张</strong></div>
      <div class="summary-item hl"><span>租金应收合计</span><strong>¥{{ money(rentTotalDue) }}</strong></div>
      <div class="summary-item"><span>物业费通知单</span><strong>{{ propertyNotices.length }} 张</strong></div>
      <div class="summary-item hl-green"><span>物业管理费应收合计</span><strong>¥{{ money(propertyTotalDue) }}</strong></div>
      <div class="summary-item total"><span>租金 + 物业费总计</span><strong>¥{{ money(rentTotalDue + propertyTotalDue) }}</strong></div>
    </div>

    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" :disabled="locked" :loading="generating" @click="generate">
          {{ notices.length ? '重新生成通知单' : '生成租金与物业费通知单' }}
        </el-button>
        <el-button @click="openHeader">收取单位与通知单抬头</el-button>
        <el-button :type="dingTalkEnabled ? 'success' : ''" plain @click="openDingTalkConfig('webhook')">钉钉联动配置</el-button>
        <el-badge :value="inboxPendingCount" :hidden="inboxPendingCount <= 0" type="danger">
          <el-button type="success" plain @click="inboxVisible = true">钉钉收票箱</el-button>
        </el-badge>
        <el-badge :value="pendingInvoiceNotices.length" :hidden="pendingInvoiceNotices.length <= 0" type="warning">
          <el-button type="warning" plain :loading="notifyingInvoice" :disabled="!propertyNotices.length" @click="notifyInvoiceBatch">
            通知财务开票
          </el-button>
        </el-badge>
        <el-dropdown trigger="click" @command="onSealCommand">
          <el-button :type="anyLeaseSealEnabled ? 'danger' : ''" plain>
            <span v-if="anyLeaseSealEnabled" class="seal-dot" />
            电子印章
            <el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item disabled>── 租金通知单电子印章 ──</el-dropdown-item>
              <el-dropdown-item v-for="s in seals" :key="'r-' + s.id" :command="`RENT:${s.id}`">
                <div class="seal-drop-item">
                  <img v-if="s.imageData" :src="s.imageData" class="seal-drop-img" alt="" />
                  <span>{{ s.name }}</span>
                  <el-tag v-if="rentSeal?.enabled === 1 && String(rentSeal.sealId) === String(s.id)" size="small" type="danger" effect="plain">已应用</el-tag>
                </div>
              </el-dropdown-item>
              <el-dropdown-item command="RENT:design">调整租金通知单印章位置/大小</el-dropdown-item>
              <el-dropdown-item divided disabled>── 物业管理费通知单电子印章 ──</el-dropdown-item>
              <el-dropdown-item v-for="s in seals" :key="'p-' + s.id" :command="`PROPERTY:${s.id}`">
                <div class="seal-drop-item">
                  <img v-if="s.imageData" :src="s.imageData" class="seal-drop-img" alt="" />
                  <span>{{ s.name }}</span>
                  <el-tag v-if="propertySeal?.enabled === 1 && String(propertySeal.sealId) === String(s.id)" size="small" type="danger" effect="plain">已应用</el-tag>
                </div>
              </el-dropdown-item>
              <el-dropdown-item command="PROPERTY:design">调整物业费通知单印章位置/大小</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button :disabled="!notices.length" @click="exportExcel"><el-icon><Download /></el-icon>导出 Excel</el-button>
        <el-button :disabled="!rentNotices.length" @click="printBatch(rentNotices)"><el-icon><Printer /></el-icon>打印全部租金通知单</el-button>
        <el-button type="primary" plain :disabled="!rentNotices.length || !!downloadingPdf" :loading="downloadingPdf === 'RENT'" @click="downloadBatch(rentNotices, 'RENT')">
          <el-icon><Download /></el-icon>{{ downloadingPdf === 'RENT' ? downloadProgressText : '下载全部租金通知单' }}
        </el-button>
        <el-button :disabled="!propertyNotices.length" @click="printBatch(propertyNotices)"><el-icon><Printer /></el-icon>打印全部物业费通知单</el-button>
        <el-button type="primary" plain :disabled="!propertyNotices.length || !!downloadingPdf" :loading="downloadingPdf === 'PROPERTY'" @click="downloadBatch(propertyNotices, 'PROPERTY')">
          <el-icon><Download /></el-icon>{{ downloadingPdf === 'PROPERTY' ? downloadProgressText : '下载全部物业费通知单' }}
        </el-button>
        <el-button :disabled="!selected.length" @click="printSelected">打印选中</el-button>
        <el-button type="danger" plain :disabled="!selected.length" @click="deleteSelected">
          <el-icon><Delete /></el-icon>删除选中<span v-if="selected.length">（{{ selected.length }}）</span>
        </el-button>
        <el-button type="danger" plain :disabled="!notices.length" @click="deleteAll">一键删除全部</el-button>
        <el-button v-if="!locked" type="success" :disabled="!notices.length || period?.noticeStale" @click="confirm">确认出账</el-button>
        <el-button v-else type="warning" @click="revoke">撤销确认</el-button>
        <el-button v-if="notices.length" type="warning" plain @click="openCalibrateDialog">
          校准应收（核对原表/尾差）
        </el-button>
      </div>
      <div class="toolbar-tip">
        租金与物业管理费的收取单位不同，系统按租户自动分别生成「租金缴费通知单」和「物业管理费缴费通知单」（同一租户多份合同合并在一张单内分行列示）。确认出账后将分别生成「租金」和「物业费」两类财务账单。
      </div>

      <FeeFilterBar :model="filter" :companies="opts.companies" :floors="opts.floors">
        分租户汇总 {{ viewSummaryRows.length }} / {{ summaryRows.length }} 户 · 合计 ¥{{ money(viewSummaryRows.reduce((s, r) => s + r.totalDue, 0)) }}
      </FeeFilterBar>

      <!-- 表 1: 月度汇总 - 分租户 -->
      <h4 class="section-title">月度汇总（分租户）</h4>
      <el-table :data="viewSummaryRows" v-loading="loading" border size="small" show-summary :summary-method="tenantSummary">
        <el-table-column type="index" label="序号" width="55" />
        <el-table-column prop="tenantName" label="租户/公司名称" min-width="200" show-overflow-tooltip />
        <el-table-column prop="unitName" label="楼层/区域" min-width="200" show-overflow-tooltip />
        <el-table-column label="计租面积(㎡)" width="110" align="right">
          <template #default="{ row }">{{ num(row.leaseArea) }}</template>
        </el-table-column>
        <el-table-column label="应付租金(元)" width="135" align="right">
          <template #default="{ row }">¥{{ money(row.rentDue) }}</template>
        </el-table-column>
        <el-table-column label="租金缴费" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.rentNotice" :type="payStatusMeta(row.rentNotice).type" size="small">
              {{ payStatusMeta(row.rentNotice).shortLabel }}
            </el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="应付物业管理费(元)" width="150" align="right">
          <template #default="{ row }">¥{{ money(row.propertyDue) }}</template>
        </el-table-column>
        <el-table-column label="物业费缴费" width="95" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.propertyNotice" :type="payStatusMeta(row.propertyNotice).type" size="small">
              {{ payStatusMeta(row.propertyNotice).shortLabel }}
            </el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="应付合计(元)" width="140" align="right">
          <template #default="{ row }"><strong>¥{{ money(row.totalDue) }}</strong></template>
        </el-table-column>
      </el-table>
      <div v-if="!loading && !notices.length" class="empty-tip">本月还没有生成租金与物业管理费通知单，请点击上方「生成租金与物业费通知单」。</div>

      <!-- 表 2: 租金缴费通知单 -->
      <div class="notice-group-head">
        <h4 class="section-title">
          租金缴费通知单（{{ viewRentNotices.length }} 张）
          <el-tag type="primary" effect="plain" size="small" style="margin-left: 8px">收取单位：{{ period?.rentPayeeName || '待配置' }}</el-tag>
        </h4>
      </div>
      <el-table ref="rentTable" :data="viewRentNotices" border size="small" row-key="id" class="notice-table"
                :row-class-name="({ row }) => noticeRowClass(row)"
                show-summary :summary-method="noticeSummary"
                @selection-change="(rows) => (selectedRent = rows)">
        <el-table-column type="selection" width="45" />
        <el-table-column type="index" label="序号" width="55" />
        <el-table-column prop="noticeNo" label="单据编号" width="190" />
        <el-table-column prop="tenantName" label="租户/公司名称" min-width="190" show-overflow-tooltip />
        <el-table-column prop="unitName" label="楼层/区域" min-width="170" show-overflow-tooltip />
        <el-table-column prop="payeeName" label="收取单位" min-width="150" show-overflow-tooltip />
        <el-table-column label="标准租金" width="120" align="right"><template #default="{ row }">¥{{ money(row.standardAmount) }}</template></el-table-column>
        <el-table-column label="费用小计" width="120" align="right"><template #default="{ row }">¥{{ money(row.subtotal) }}</template></el-table-column>
        <el-table-column label="本期应收合计" width="130" align="right"><template #default="{ row }"><strong>¥{{ money(row.totalDue) }}</strong></template></el-table-column>
        <el-table-column label="实收" width="120" align="right">
          <template #default="{ row }">
            <span
              v-if="row.receivedAmount != null"
              :class="Math.abs(Number(row.receivedAmount) - Number(row.totalDue || 0)) >= 0.01 ? 'received-diff' : 'received-ok'"
              :title="Math.abs(Number(row.receivedAmount) - Number(row.totalDue || 0)) >= 0.01 ? `实收与应收差额 ¥${money(Number(row.receivedAmount) - Number(row.totalDue || 0))}` : '回执实收与应收一致'"
            >¥{{ money(row.receivedAmount) }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="缴费状态" width="92" align="center">
          <template #default="{ row }"><el-tag :type="payStatusMeta(row).type" size="small">{{ payStatusMeta(row).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="开票状态" width="90" align="center">
          <template #default="{ row }">
            <span v-if="Number(row.invoiceStatus) === 1" class="rainbow-badge">已开票</span>
            <el-tag v-else type="info" size="small">未开票</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="305" fixed="right">
          <template #default="{ row }">
            <el-button link type="success" @click="openPayment(row)">缴费</el-button>
            <el-button link class="invoice-btn" @click="openInvoice(row)">发票</el-button>
            <el-button link type="primary" @click="preview(row)">预览</el-button>
            <el-button link type="primary" @click="printBatch([row])">打印</el-button>
            <el-button link type="primary" :disabled="locked" @click="openEdit(row)">调整</el-button>
            <el-button link type="danger" @click="deleteOne(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 表 3: 物业管理费缴费通知单 -->
      <div class="notice-group-head">
        <h4 class="section-title">
          物业管理费缴费通知单（{{ viewPropertyNotices.length }} 张）
          <el-tag type="success" effect="plain" size="small" style="margin-left: 8px">收取单位：{{ period?.propertyPayeeName || '待配置' }}</el-tag>
        </h4>
      </div>
      <el-table ref="propertyTable" :data="viewPropertyNotices" border size="small" row-key="id" class="notice-table"
                :row-class-name="({ row }) => noticeRowClass(row)"
                show-summary :summary-method="noticeSummary"
                @selection-change="(rows) => (selectedProperty = rows)">
        <el-table-column type="selection" width="45" />
        <el-table-column type="index" label="序号" width="55" />
        <el-table-column prop="noticeNo" label="单据编号" width="190" />
        <el-table-column prop="tenantName" label="租户/公司名称" min-width="190" show-overflow-tooltip />
        <el-table-column prop="unitName" label="楼层/区域" min-width="170" show-overflow-tooltip />
        <el-table-column prop="payeeName" label="收取单位" min-width="150" show-overflow-tooltip />
        <el-table-column label="标准物业费" width="120" align="right"><template #default="{ row }">¥{{ money(row.standardAmount) }}</template></el-table-column>
        <el-table-column label="费用小计" width="120" align="right"><template #default="{ row }">¥{{ money(row.subtotal) }}</template></el-table-column>
        <el-table-column label="本期应收合计" width="130" align="right"><template #default="{ row }"><strong>¥{{ money(row.totalDue) }}</strong></template></el-table-column>
        <el-table-column label="实收" width="120" align="right">
          <template #default="{ row }">
            <span
              v-if="row.receivedAmount != null"
              :class="Math.abs(Number(row.receivedAmount) - Number(row.totalDue || 0)) >= 0.01 ? 'received-diff' : 'received-ok'"
              :title="Math.abs(Number(row.receivedAmount) - Number(row.totalDue || 0)) >= 0.01 ? `实收与应收差额 ¥${money(Number(row.receivedAmount) - Number(row.totalDue || 0))}` : '回执实收与应收一致'"
            >¥{{ money(row.receivedAmount) }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="缴费状态" width="92" align="center">
          <template #default="{ row }"><el-tag :type="payStatusMeta(row).type" size="small">{{ payStatusMeta(row).label }}</el-tag></template>
        </el-table-column>
        <el-table-column label="开票状态" width="90" align="center">
          <template #default="{ row }">
            <span v-if="Number(row.invoiceStatus) === 1" class="rainbow-badge">已开票</span>
            <el-tag v-else type="info" size="small">未开票</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="375" fixed="right">
          <template #default="{ row }">
            <el-button link type="success" @click="openPayment(row)">缴费</el-button>
            <el-button link class="invoice-btn" @click="openInvoice(row)">发票</el-button>
            <el-button v-if="(Number(row.paymentStatus) === 1 || Number(row.paymentStatus) === 2) && Number(row.invoiceStatus) !== 1"
                       link type="warning" :loading="notifyingRowId === row.id" @click="notifyInvoiceOne(row)">通知开票</el-button>
            <el-button link type="primary" @click="preview(row)">预览</el-button>
            <el-button link type="primary" @click="printBatch([row])">打印</el-button>
            <el-button link type="primary" :disabled="locked" @click="openEdit(row)">调整</el-button>
            <el-button link type="danger" @click="deleteOne(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 收取单位与通知单抬头弹窗 -->
    <el-dialog v-model="headerDialog.visible" title="收取单位与通知单抬头（租金与物业费分开配置）" width="740px">
      <el-form :model="headerForm" label-width="135px" size="small">
        <el-form-item label="缴费单位">
          <el-select v-model="headerTarget" filterable style="width: 100%" @change="onHeaderTargetChange">
            <el-option value="" label="全部缴费单位（通用抬头）">
              <div class="header-opt-row">
                <span><strong>全部缴费单位（通用抬头）</strong></span>
                <el-tag size="small" type="info" effect="plain">通用</el-tag>
              </div>
            </el-option>
            <el-option v-for="t in headerTenantChoices" :key="t" :value="t" :label="`${t}（${headerProfilesMap[t] ? '定制' : '通用'}）`">
              <div class="header-opt-row">
                <span>{{ t }}</span>
                <el-tag size="small" :type="headerProfilesMap[t] ? 'warning' : 'info'" effect="plain">
                  {{ headerProfilesMap[t] ? '定制' : '通用' }}
                </el-tag>
              </div>
            </el-option>
          </el-select>
          <div class="header-scope-tip">
            <template v-if="headerTarget">
              当前为 <strong>{{ headerTarget }}</strong> 的{{ headerProfilesMap[headerTarget] ? '定制' : '独立' }}抬头；保存后该单位标记为「定制」，以后每月生成通知单都会自动沿用这里的修改（如独立缴费截止日）。
            </template>
            <template v-else>
              当前为全体未定制单位共用的「通用抬头」；如需给某家单位单独设置缴费截止日或收款信息，请从上方下拉选择具体缴费单位。
            </template>
          </div>
        </el-form-item>
        <el-divider />
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="园区名称"><el-input v-model="headerForm.parkName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="单据编号前缀"><el-input v-model="headerForm.noticePrefix" placeholder="如 DIPARK" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="计费期间起"><el-date-picker v-model="headerForm.periodStart" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="计费期间止"><el-date-picker v-model="headerForm.periodEnd" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="开具日期"><el-date-picker v-model="headerForm.issueDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="缴费截止日"><el-date-picker v-model="headerForm.dueDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
        </el-row>

        <el-divider content-position="left">租金收取单位与收款账户</el-divider>
        <el-form-item label="租金收取单位"><el-input v-model="headerForm.rentPayeeName" placeholder="如 广州XX置业有限公司" /></el-form-item>
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="租金联系人"><el-input v-model="headerForm.rentContactName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="租金联系电话"><el-input v-model="headerForm.rentContactPhone" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="租金收款账户/方式"><el-input v-model="headerForm.rentPaymentAccount" type="textarea" :rows="3" placeholder="户名 / 开户行 / 银行账号" /></el-form-item>

        <el-divider content-position="left">物业管理费收取单位与收款账户</el-divider>
        <el-form-item label="物业管理费收取单位"><el-input v-model="headerForm.propertyPayeeName" placeholder="如 广州XX物业管理有限公司" /></el-form-item>
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="物业费联系人"><el-input v-model="headerForm.propertyContactName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="物业费联系电话"><el-input v-model="headerForm.propertyContactPhone" /></el-form-item></el-col>
        </el-row>
        <el-form-item label="物业费收款账户/方式"><el-input v-model="headerForm.propertyPaymentAccount" type="textarea" :rows="3" placeholder="户名 / 开户行 / 银行账号" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="headerTarget && headerProfilesMap[headerTarget]" type="warning" plain :disabled="locked" :loading="headerDialog.saving" @click="resetHeaderToGeneral">恢复通用</el-button>
        <el-button @click="headerDialog.visible = false">取消</el-button>
        <el-button type="primary" :disabled="locked" :loading="headerDialog.saving" @click="saveHeader">
          {{ headerTarget ? '保存为该单位定制抬头' : '保存通用抬头' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 调整单张通知单 -->
    <el-dialog v-model="editDialog.visible" :title="`调整通知单 - ${editForm.noticeNo || ''}`" width="960px" top="4vh" destroy-on-close>
      <el-form :model="editForm" label-width="112px" size="small">
        <el-divider content-position="left">通知单抬头与基本信息（仅对本张通知单生效）</el-divider>
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="园区名称"><el-input v-model="editForm.parkName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="单据编号"><el-input v-model="editForm.noticeNo" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="收取单位"><el-input v-model="editForm.payeeName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="租户/公司名称"><el-input v-model="editForm.tenantName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="楼层/区域"><el-input v-model="editForm.unitName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="对应协议编号"><el-input v-model="editForm.agreementNo" /></el-form-item></el-col>
          <el-col :span="12">
            <el-form-item label="收费期间">
              <div style="display:flex;align-items:center;gap:6px;width:100%">
                <el-date-picker v-model="editForm.periodStart" type="date" value-format="YYYY-MM-DD" style="flex:1" />
                <span>~</span>
                <el-date-picker v-model="editForm.periodEnd" type="date" value-format="YYYY-MM-DD" style="flex:1" />
              </div>
            </el-form-item>
          </el-col>
          <el-col :span="6"><el-form-item label="开具日期" label-width="72px"><el-date-picker v-model="editForm.issueDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="6"><el-form-item label="缴费截止日" label-width="82px"><el-date-picker v-model="editForm.dueDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="计租面积(㎡)"><el-input-number v-model="editForm.leaseArea" :min="0" :precision="2" :controls="false" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="联系人" label-width="64px"><el-input v-model="editForm.contactName" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="联系电话" label-width="74px"><el-input v-model="editForm.contactPhone" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="收款账户/方式"><el-input v-model="editForm.paymentAccount" type="textarea" :rows="2" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="已付金额"><el-input-number v-model="editForm.paidAmount" :min="0" :precision="2" :controls="false" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="前期欠费"><el-input-number v-model="editForm.priorArrears" :min="0" :precision="2" :controls="false" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="备注"><el-input v-model="editForm.remark" type="textarea" :rows="2" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <div class="items-head">
        <strong>收费明细</strong>
        <el-button type="primary" size="small" @click="addManual"><el-icon><Plus /></el-icon>新增调整项</el-button>
      </div>
      <el-table :data="editItems" border size="small">
        <el-table-column prop="seq" label="序号" width="55" align="center" />
        <el-table-column label="费用项目" min-width="140">
          <template #default="{ row }">
            <span v-if="row.auto">{{ row.feeItem }}（{{ row.unitName }}）</span>
            <el-input v-else v-model="row.feeItem" size="small" placeholder="如 违约金/补差/减免" />
          </template>
        </el-table-column>
        <el-table-column label="金额(元)" width="130" align="right">
          <template #default="{ row }">
            <span v-if="row.auto">¥{{ money(row.amount) }}</span>
            <el-input-number v-else v-model="row.amount" size="small" :precision="2" :controls="false" style="width: 110px" />
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="200">
          <template #default="{ row }"><el-input v-model="row.remark" size="small" /></template>
        </el-table-column>
        <el-table-column label="操作" width="68" align="center">
          <template #default="{ row, $index }">
            <el-button v-if="!row.auto" link type="danger" size="small" @click="editItems.splice($index, 1)">删除</el-button>
            <span v-else class="muted">自动</span>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="editDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="editDialog.saving" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 预览 -->
    <el-dialog v-model="previewDialog.visible" width="1100px" top="4vh" :title="previewDialog.title" destroy-on-close>
      <iframe class="preview-frame" :srcdoc="previewDialog.html" />
      <template #footer>
        <el-button @click="previewDialog.visible = false">关闭</el-button>
        <el-button type="primary" @click="printBatch([previewDialog.notice])">打印</el-button>
      </template>
    </el-dialog>

    <LeaseNoticePayment v-model="paymentDialog.visible" :notice="paymentDialog.notice" @saved="paymentSaved" />
    <NoticeInvoiceDialog v-model="invoiceDialog.visible" :notice="invoiceDialog.notice" mode="lease" @saved="invoiceSaved" />
    <NoticeSealDesigner
      v-model="sealDesigner.visible"
      :template-key="sealDesigner.category === 'RENT' ? 'LEASE_RENT_NOTICE' : 'LEASE_PROPERTY_NOTICE'"
      :title="sealDesigner.category === 'RENT' ? '租金缴费通知单 · 电子印章模板排版' : '物业管理费缴费通知单 · 电子印章模板排版'"
      :notice-markup="sealSampleMarkup"
      :seals="seals"
      :placement="sealDesigner.category === 'RENT' ? rentSeal : propertySeal"
      :initial-seal-id="sealDesigner.initialSealId"
      @saved="onSealSaved"
    />
    <DingTalkInvoiceConfigDialog v-model="dingTalkVisible" :default-tab="dingTalkTab" @saved="onDingTalkSaved" />
    <DingTalkInvoiceInboxDialog
      v-model="inboxVisible"
      @open-config="openDingTalkConfig('stream')"
      @changed="onInboxChanged"
    />

    <!-- 校准应收（核对原表/尾差） -->
    <el-dialog
      v-model="calibrateDialog.visible"
      :title="`校准应收（${monthLabel} · 租金与物业管理费）`"
      width="920px"
      top="5vh"
      destroy-on-close
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
        title="说明：若应收金额与回执实收或实际核算存在尾差，可直接修改右侧「正确应收金额」，或一键将 10 元以内小额尾差按已识别回执实收抹平。保存后仅通过「核算差异校准」行调平，保留全部原始明细、回执与发票；未在财务收款的关联账单将同步更新。"
      />
      <div class="cal-toolbar">
        <el-button size="small" type="success" plain :disabled="calibrateDialog.saving" @click="calibrateSmallDiffsToReceived">
          微差行按回执实收抹平（≤ ¥10）
        </el-button>
        <span class="cal-summary">
          本次待调整 <strong>{{ calibrateChangedRows.length }}</strong> 户 ·
          调整后合计 <strong>¥{{ money(calibrateTotalAfter) }}</strong>
          <template v-if="Math.abs(calibrateTotalAfter - (rentTotalDue + propertyTotalDue)) >= 0.01">
            （差额 {{ calibrateTotalAfter - (rentTotalDue + propertyTotalDue) >= 0 ? '+' : '' }}{{ money(calibrateTotalAfter - (rentTotalDue + propertyTotalDue)) }}）
          </template>
        </span>
      </div>
      <el-table :data="calibrateDialog.rows" size="small" border stripe max-height="420">
        <el-table-column label="费用类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.feeCategory === 'RENT' ? 'primary' : 'success'" size="small">
              {{ row.feeCategory === 'RENT' ? '租金' : '物业费' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="noticeNo" label="单据编号" width="165" />
        <el-table-column prop="tenantName" label="租户/公司名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="当前系统应收" width="115" align="right">
          <template #default="{ row }">¥{{ money(row.currentTotalDue) }}</template>
        </el-table-column>
        <el-table-column label="已识别回执实收" width="120" align="right">
          <template #default="{ row }">
            <span v-if="row.receivedAmount != null">¥{{ money(row.receivedAmount) }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="正确应收金额（可修改）" width="155" align="right">
          <template #default="{ row }">
            <el-input-number v-model="row.targetTotalDue" :min="0" :precision="2" :controls="false" size="small" style="width: 130px" />
          </template>
        </el-table-column>
        <el-table-column label="校准差额" width="95" align="right">
          <template #default="{ row }">
            <span v-if="Math.abs(Number(row.targetTotalDue || 0) - Number(row.currentTotalDue || 0)) >= 0.01"
                  :style="{ color: Number(row.targetTotalDue) > Number(row.currentTotalDue) ? '#15803d' : '#dc2626', fontWeight: 600 }">
              {{ Number(row.targetTotalDue) >= Number(row.currentTotalDue) ? '+' : '' }}{{ money(Number(row.targetTotalDue) - Number(row.currentTotalDue)) }}
            </span>
            <span v-else class="muted">0.00</span>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button :disabled="calibrateDialog.saving" @click="calibrateDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="calibrateDialog.saving" :disabled="!calibrateChangedRows.length" @click="submitCalibration">
          确认校准应收（{{ calibrateChangedRows.length }} 户）
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowLeft, Delete, Download, Plus, Printer } from '@element-plus/icons-vue'
import { leaseFeeApi, noticeAiApi, noticeHeaderProfileApi } from '@/api/energy'
import { buildTenantChoices, resolveProfileDateForMonth } from '../noticeHeaderHelper'
import { sealApi } from '@/api/oa'
import { BILL_KINDS, applyFilter, downloadBlob, filterOptions, money, num } from '../feePeriod'
import { LEASE_NOTICE_CSS, leaseNoticeHtml, printLeaseNotices } from '../leaseNoticePrint'
import { downloadNoticesAsSeparatePdfsZip } from '../noticePdfBatchDownload'
import { parseHeaderOverride } from '../noticePrint'
import FeeBillFiles from './FeeBillFiles.vue'
import NoticeBatchAiUpload from './NoticeBatchAiUpload.vue'
import FeeFilterBar from './FeeFilterBar.vue'
import LeaseNoticePayment from './LeaseNoticePayment.vue'
import NoticeInvoiceDialog from './NoticeInvoiceDialog.vue'
import NoticeSealDesigner from './NoticeSealDesigner.vue'
import DingTalkInvoiceConfigDialog from './DingTalkInvoiceConfigDialog.vue'
import DingTalkInvoiceInboxDialog from './DingTalkInvoiceInboxDialog.vue'

const props = defineProps({ month: { type: String, required: true } })
defineEmits(['back'])
const dingTalkVisible = ref(false)
const dingTalkTab = ref('webhook')
const dingTalkEnabled = ref(false)
const inboxVisible = ref(false)
const inboxPendingCount = ref(0)
const notifyingInvoice = ref(false)
const notifyingRowId = ref(null)
const rentTable = ref(null)
const propertyTable = ref(null)
const selectedRent = ref([])
const selectedProperty = ref([])
const selected = computed(() => [...selectedRent.value, ...selectedProperty.value])

function openDingTalkConfig(tab = 'webhook') {
  dingTalkTab.value = tab
  dingTalkVisible.value = true
}

async function loadDingTalkStatus() {
  try {
    const [cfg, st] = await Promise.all([
      noticeAiApi.getDingTalkConfig(),
      noticeAiApi.getDingTalkStreamStatus().catch(() => null)
    ])
    dingTalkEnabled.value = cfg?.enabled === 1 && !!cfg?.webhookUrl
    if (st) {
      inboxPendingCount.value = Number(st.pendingCount || 0)
    }
  } catch { /* ignore */ }
}

function onDingTalkSaved(cfg) {
  dingTalkEnabled.value = cfg?.enabled === 1 && !!cfg?.webhookUrl
  setTimeout(loadDingTalkStatus, 1200)
}

async function onInboxChanged() {
  await loadDingTalkStatus()
  await load()
}

onMounted(() => loadDingTalkStatus())

const period = ref(null)
const notices = ref([])
const loading = ref(false)
const generating = ref(false)
const seals = ref([])
const rentSeal = ref(null)
const propertySeal = ref(null)
const sealDesigner = reactive({ visible: false, category: 'RENT', initialSealId: null })
const anyLeaseSealEnabled = computed(() => rentSeal.value?.enabled === 1 || propertySeal.value?.enabled === 1)

const locked = computed(() => period.value?.status === 'CONFIRMED')
const monthLabel = computed(() => `${props.month.slice(0, 4)}年${Number(props.month.slice(5))}月`)

const filter = reactive({ company: '', floor: '' })
const opts = computed(() => filterOptions(notices.value, (n) => n.tenantName, (n) => n.unitName))

const rentNotices = computed(() => notices.value.filter((n) => n.feeCategory === 'RENT'))
const propertyNotices = computed(() => notices.value.filter((n) => n.feeCategory === 'PROPERTY'))
const viewRentNotices = computed(() => applyFilter(rentNotices.value, filter, (n) => n.tenantName, (n) => n.unitName))
const viewPropertyNotices = computed(() => applyFilter(propertyNotices.value, filter, (n) => n.tenantName, (n) => n.unitName))
const pendingInvoiceNotices = computed(() =>
  (viewPropertyNotices.value || []).filter((n) => (Number(n.paymentStatus) === 1 || Number(n.paymentStatus) === 2) && Number(n.invoiceStatus) !== 1)
)

const rentTotalDue = computed(() => rentNotices.value.reduce((s, n) => s + Number(n.totalDue || 0), 0))
const propertyTotalDue = computed(() => propertyNotices.value.reduce((s, n) => s + Number(n.totalDue || 0), 0))

const summaryRows = computed(() => {
  const map = new Map()
  for (const n of notices.value) {
    const key = n.tenantName || '-'
    const cur = map.get(key) || { tenantName: key, unitName: n.unitName, leaseArea: Number(n.leaseArea || 0), rentDue: 0, propertyDue: 0, totalDue: 0, rentNotice: null, propertyNotice: null }
    if (n.feeCategory === 'RENT') { cur.rentDue += Number(n.totalDue || 0); cur.rentNotice = n }
    else { cur.propertyDue += Number(n.totalDue || 0); cur.propertyNotice = n }
    cur.totalDue = Math.round((cur.rentDue + cur.propertyDue) * 100) / 100
    map.set(key, cur)
  }
  return [...map.values()]
})
const viewSummaryRows = computed(() => applyFilter(summaryRows.value, filter, (r) => r.tenantName, (r) => r.unitName))

async function loadSealData() {
  try {
    const [list, rSeal, pSeal] = await Promise.all([
      sealApi.list({ onlyEnabled: true }),
      sealApi.getPlacement('LEASE_RENT_NOTICE'),
      sealApi.getPlacement('LEASE_PROPERTY_NOTICE')
    ])
    seals.value = list || []
    rentSeal.value = rSeal || null
    propertySeal.value = pSeal || null
  } catch {
    // ignore
  }
}

async function load() {
  loading.value = true
  try {
    period.value = await leaseFeeApi.open(props.month)
    notices.value = await leaseFeeApi.notices(period.value.id) || []
    selectedRent.value = []
    selectedProperty.value = []
    await loadSealData()
  } finally {
    loading.value = false
  }
}
watch(() => props.month, load, { immediate: true })

async function generate() {
  generating.value = true
  try {
    const r = await leaseFeeApi.generate(period.value.id)
    period.value = r.period
    notices.value = r.notices || []
    ElMessage.success(`已生成 ${notices.value.length} 张通知单（租金与物业管理费已按收取单位分开出单）`)
  } finally {
    generating.value = false
  }
}

const headerDialog = reactive({ visible: false, saving: false })
const headerForm = reactive({})
const headerTarget = ref('')
const headerProfiles = ref([])
const headerLedgerContracts = ref([])
const headerProfilesMap = computed(() => {
  const m = {}
  for (const p of headerProfiles.value) {
    if (p?.tenantName) m[p.tenantName.trim()] = p
  }
  return m
})
const headerTenantChoices = computed(() =>
  buildTenantChoices(headerLedgerContracts.value, notices.value, headerProfiles.value)
)

function fillHeaderFormFor(target) {
  const base = period.value || {}
  if (!target) {
    Object.assign(headerForm, { ...base })
    return
  }
  const prof = headerProfilesMap.value[target]
  const ym = base.period || props.month
  Object.assign(headerForm, {
    ...base,
    parkName: prof?.parkName || base.parkName || '',
    noticePrefix: prof?.noticePrefix || base.noticePrefix || '',
    periodStart: (prof?.periodStart && String(prof.periodStart).startsWith(ym)) ? prof.periodStart : base.periodStart,
    periodEnd: (prof?.periodEnd && String(prof.periodEnd).startsWith(ym)) ? prof.periodEnd : base.periodEnd,
    issueDate: resolveProfileDateForMonth(prof?.issueDate, prof?.issueMonthOffset, prof?.issueDay, ym) || base.issueDate,
    dueDate: resolveProfileDateForMonth(prof?.dueDate, prof?.dueMonthOffset, prof?.dueDay, ym) || base.dueDate,
    rentPayeeName: prof?.rentPayeeName || base.rentPayeeName || '',
    rentContactName: prof?.rentContactName || base.rentContactName || '',
    rentContactPhone: prof?.rentContactPhone || base.rentContactPhone || '',
    rentPaymentAccount: prof?.rentPaymentAccount || base.rentPaymentAccount || '',
    propertyPayeeName: prof?.propertyPayeeName || base.propertyPayeeName || '',
    propertyContactName: prof?.propertyContactName || base.propertyContactName || '',
    propertyContactPhone: prof?.propertyContactPhone || base.propertyContactPhone || '',
    propertyPaymentAccount: prof?.propertyPaymentAccount || base.propertyPaymentAccount || ''
  })
}

function onHeaderTargetChange(val) {
  fillHeaderFormFor(val)
}

async function openHeader() {
  headerTarget.value = ''
  fillHeaderFormFor('')
  headerDialog.visible = true
  try {
    const [profs, contracts] = await Promise.all([
      noticeHeaderProfileApi.list('LEASE'),
      leaseFeeApi.contracts(false)
    ])
    headerProfiles.value = profs || []
    headerLedgerContracts.value = contracts || []
  } catch { /* ignore */ }
}

async function saveHeader() {
  headerDialog.saving = true
  try {
    if (!headerTarget.value) {
      period.value = await leaseFeeApi.update({ ...headerForm })
      headerDialog.visible = false
      ElMessage.success(notices.value.length ? '通用抬头已保存；点「重新生成通知单」可将新收取单位同步到各户通知单' : '通用抬头已保存')
    } else {
      await noticeHeaderProfileApi.save({
        scopeType: 'LEASE',
        tenantName: headerTarget.value,
        referencePeriod: period.value?.period || props.month,
        periodId: period.value?.id,
        parkName: headerForm.parkName,
        noticePrefix: headerForm.noticePrefix,
        periodStart: headerForm.periodStart,
        periodEnd: headerForm.periodEnd,
        issueDate: headerForm.issueDate,
        dueDate: headerForm.dueDate,
        rentPayeeName: headerForm.rentPayeeName,
        rentContactName: headerForm.rentContactName,
        rentContactPhone: headerForm.rentContactPhone,
        rentPaymentAccount: headerForm.rentPaymentAccount,
        propertyPayeeName: headerForm.propertyPayeeName,
        propertyContactName: headerForm.propertyContactName,
        propertyContactPhone: headerForm.propertyContactPhone,
        propertyPaymentAccount: headerForm.propertyPaymentAccount
      })
      headerProfiles.value = (await noticeHeaderProfileApi.list('LEASE')) || []
      await load()
      ElMessage.success(`已保存「${headerTarget.value}」的定制抬头，后续生成通知单将自动沿用`)
    }
  } finally {
    headerDialog.saving = false
  }
}

async function resetHeaderToGeneral() {
  if (!headerTarget.value) return
  headerDialog.saving = true
  try {
    await noticeHeaderProfileApi.remove('LEASE', headerTarget.value, period.value?.id)
    headerProfiles.value = (await noticeHeaderProfileApi.list('LEASE')) || []
    fillHeaderFormFor(headerTarget.value)
    await load()
    ElMessage.success(`「${headerTarget.value}」已恢复为通用抬头`)
  } finally {
    headerDialog.saving = false
  }
}

const editDialog = reactive({ visible: false, saving: false })
const editForm = reactive({})
const editItems = ref([])
function openEdit(row) {
  const p = period.value || {}
  const ov = parseHeaderOverride(row.headerOverrideJson)
  const isRent = row.feeCategory === 'RENT'
  Object.assign(editForm, {
    id: row.id, noticeNo: row.noticeNo || '', tenantName: row.tenantName, unitName: row.unitName,
    agreementNo: row.agreementNo || '', leaseArea: Number(row.leaseArea || 0),
    payeeName: row.payeeName || (isRent ? p.rentPayeeName : p.propertyPayeeName) || '',
    paymentAccount: row.paymentAccount || (isRent ? p.rentPaymentAccount : p.propertyPaymentAccount) || '',
    parkName: ov.parkName || p.parkName || '',
    periodStart: ov.periodStart || p.periodStart || null,
    periodEnd: ov.periodEnd || p.periodEnd || null,
    issueDate: ov.issueDate || p.issueDate || null,
    dueDate: ov.dueDate || p.dueDate || null,
    contactName: ov.contactName ?? (isRent ? p.rentContactName : p.propertyContactName) ?? '',
    contactPhone: ov.contactPhone ?? (isRent ? p.rentContactPhone : p.propertyContactPhone) ?? '',
    paidAmount: Number(row.paidAmount || 0), priorArrears: Number(row.priorArrears || 0), remark: row.remark || ''
  })
  editItems.value = (row.items || []).map((it) => ({
    id: it.id, auto: !(it.manualFlag === 1 || it.itemType === 'CUSTOM'), seq: it.seq,
    feeItem: it.feeItem, unitName: it.unitName, amount: Number(it.amount || 0), remark: it.remark || ''
  }))
  editDialog.visible = true
}
function addManual() {
  editItems.value.push({ id: null, auto: false, seq: String(editItems.value.length + 1), feeItem: '', amount: 0, remark: '' })
}
async function saveEdit() {
  const manualItems = editItems.value.filter((r) => !r.auto).map((r) => ({ feeItem: r.feeItem, amount: r.amount, remark: r.remark }))
  const itemRemarks = {}
  editItems.value.filter((r) => r.auto && r.id).forEach((r) => { itemRemarks[r.id] = r.remark || '' })
  const headerOverrideJson = JSON.stringify({
    parkName: editForm.parkName || '',
    periodStart: editForm.periodStart || null,
    periodEnd: editForm.periodEnd || null,
    issueDate: editForm.issueDate || null,
    dueDate: editForm.dueDate || null,
    contactName: editForm.contactName || '',
    contactPhone: editForm.contactPhone || ''
  })
  editDialog.saving = true
  try {
    await leaseFeeApi.editNotice({
      id: editForm.id, noticeNo: editForm.noticeNo, tenantName: editForm.tenantName, unitName: editForm.unitName,
      agreementNo: editForm.agreementNo, leaseArea: editForm.leaseArea,
      payeeName: editForm.payeeName, paymentAccount: editForm.paymentAccount,
      paidAmount: editForm.paidAmount, priorArrears: editForm.priorArrears,
      remark: editForm.remark, headerOverrideJson, itemRemarks, manualItems
    })
    editDialog.visible = false
    ElMessage.success('通知单已更新')
    await load()
  } finally {
    editDialog.saving = false
  }
}

const sealSampleMarkup = computed(() => {
  const p = period.value || { parkName: 'DIPARK数智云仓产业园', period: props.month }
  const isRent = sealDesigner.category === 'RENT'
  const list = isRent ? rentNotices.value : propertyNotices.value
  const sample = list[0] || {
    feeCategory: sealDesigner.category,
    noticeNo: `${p.noticePrefix || 'DIPARK'}-${isRent ? 'ZJ' : 'WY'}-001`,
    tenantName: '示例租户有限公司',
    unitName: '1层 A区',
    leaseArea: 1200,
    subtotal: isRent ? 36000 : 6000,
    paidAmount: 0,
    priorArrears: 0,
    totalDue: isRent ? 36000 : 6000,
    items: [
      { seq: '1', feeItem: isRent ? '房屋租金' : '物业管理费', unitName: '1层 A区', leaseArea: 1200, unitPrice: isRent ? 30 : 5, standardAmount: isRent ? 36000 : 6000, discountFactor: 1, amount: isRent ? 36000 : 6000, remark: '' }
    ]
  }
  return leaseNoticeHtml(p, sample, null)
})

async function onSealCommand(cmd) {
  await loadSealData()
  const [cat, arg] = String(cmd).split(':')
  sealDesigner.category = cat === 'PROPERTY' ? 'PROPERTY' : 'RENT'
  if (arg && arg !== 'design') {
    sealDesigner.initialSealId = Number(arg)
  } else {
    const current = sealDesigner.category === 'RENT' ? rentSeal.value : propertySeal.value
    sealDesigner.initialSealId = current?.sealId || seals.value[0]?.id || null
  }
  sealDesigner.visible = true
}

function onSealSaved(saved) {
  if (sealDesigner.category === 'RENT') rentSeal.value = saved
  else propertySeal.value = saved
}

const previewDialog = reactive({ visible: false, title: '', html: '', notice: null })
function preview(row) {
  previewDialog.notice = row
  previewDialog.title = `${row.feeCategory === 'RENT' ? '租金' : '物业管理费'}通知单预览 - ${row.tenantName}`
  const placement = row.feeCategory === 'RENT' ? rentSeal.value : propertySeal.value
  previewDialog.html = `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><style>${LEASE_NOTICE_CSS}</style></head><body>${leaseNoticeHtml(period.value, row, placement)}</body></html>`
  previewDialog.visible = true
}
function printBatch(list) {
  if (!list?.length) return
  if (!printLeaseNotices(period.value, list, true, { RENT: rentSeal.value, PROPERTY: propertySeal.value })) {
    ElMessage.warning('浏览器拦截了打印窗口，请允许弹出窗口')
  }
}
function printSelected() {
  if (!selected.value.length) return
  printBatch(selected.value)
}

async function notifyInvoiceOne(row) {
  await ElMessageBox.confirm(
    `确定向钉钉财务群推送「${row.tenantName}（${row.noticeNo}）」的物业费开票通知？（将自动附带合同基础台账最新开票信息及一键传发票按钮）`,
    '通知财务开票', { type: 'info', confirmButtonText: '立即推送', cancelButtonText: '取消' })
  notifyingRowId.value = row.id
  try {
    const res = await noticeAiApi.notifyFinanceInvoice({ mode: 'lease', noticeIds: [row.id] })
    if (res?.sent > 0) ElMessage.success(`已向钉钉财务群推送「${row.tenantName}」的开票通知`)
    else ElMessage.warning('未发送成功，请检查钉钉联动配置或该单是否已开票')
  } finally {
    notifyingRowId.value = null
  }
}

async function notifyInvoiceBatch() {
  const chosen = selectedProperty.value.filter((n) => Number(n.invoiceStatus) !== 1)
  const targets = chosen.length ? chosen : pendingInvoiceNotices.value
  if (!targets.length) {
    return ElMessage.info('当前没有「已收款未开票」的物业管理费通知单（也可先勾选指定物业费通知单后再点）')
  }
  const names = targets.slice(0, 4).map((n) => n.tenantName).join('、') + (targets.length > 4 ? ` 等 ${targets.length} 家` : '')
  await ElMessageBox.confirm(
    `确定向钉钉财务群推送 ${targets.length} 家单位的物业费开票通知（${names}）？系统将自动附带合同基础台账最新开票信息。`,
    '批量通知财务开票', { type: 'info', confirmButtonText: '立即推送', cancelButtonText: '取消' })
  notifyingInvoice.value = true
  try {
    const res = await noticeAiApi.notifyFinanceInvoice({ mode: 'lease', noticeIds: targets.map((n) => n.id) })
    ElMessage.success(`已向钉钉财务群推送 ${res?.sent || 0} 条开票通知${res?.skipped ? `（跳过 ${res.skipped} 条）` : ''}`)
  } finally {
    notifyingInvoice.value = false
  }
}

const calibrateDialog = reactive({ visible: false, saving: false, rows: [] })
const calibrateChangedRows = computed(() =>
  (calibrateDialog.rows || []).filter(
    (r) => r.targetTotalDue != null && Math.abs(Number(r.targetTotalDue) - Number(r.currentTotalDue || 0)) >= 0.01
  )
)
const calibrateTotalAfter = computed(() =>
  (calibrateDialog.rows || []).reduce((s, r) => s + Math.round(Number(r.targetTotalDue || 0) * 100), 0) / 100
)

function openCalibrateDialog() {
  calibrateDialog.rows = (notices.value || []).map((n) => ({
    noticeId: n.id,
    feeCategory: n.feeCategory,
    noticeNo: n.noticeNo,
    tenantName: n.tenantName,
    unitName: n.unitName,
    currentTotalDue: Number(n.totalDue || 0),
    receivedAmount: n.receivedAmount != null ? Number(n.receivedAmount) : null,
    targetTotalDue: Number(n.totalDue || 0)
  }))
  calibrateDialog.visible = true
}

function calibrateSmallDiffsToReceived() {
  let hit = 0
  for (const r of calibrateDialog.rows) {
    if (r.receivedAmount == null || !(Number(r.receivedAmount) > 0)) continue
    const diff = Math.abs(Number(r.receivedAmount) - Number(r.currentTotalDue || 0))
    if (diff >= 0.01 && diff <= 10) {
      r.targetTotalDue = Number(r.receivedAmount)
      hit++
    }
  }
  if (!hit) {
    ElMessage.info('当前没有 10 元以内可按回执实收自动抹平的尾差行，您可直接修改「正确应收金额」列')
  } else {
    ElMessage.success(`已按回执实收填充 ${hit} 户尾差行，请核对后点击「确认校准应收」`)
  }
}

async function submitCalibration() {
  const changed = calibrateChangedRows.value
  if (!period.value?.id || !changed.length) return
  calibrateDialog.saving = true
  try {
    const payload = changed.map((r) => ({
      noticeId: r.noticeId,
      targetTotalDue: Number(r.targetTotalDue),
      remark: '核对实收/人工校准应收差异'
    }))
    const res = await leaseFeeApi.calibrate(period.value.id, payload)
    ElMessage.success(
      `已校准 ${res?.updatedNotices || changed.length} 户应收金额`
      + (res?.syncedBills ? `，同步更新 ${res.syncedBills} 张财务账单` : '')
      + (res?.skippedPaidBills ? `（${res.skippedPaidBills} 张已财务收款账单未改财务模块）` : '')
    )
    calibrateDialog.visible = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '校准失败')
  } finally {
    calibrateDialog.saving = false
  }
}

const downloadingPdf = ref('')
const downloadProgressText = ref('打包中...')
async function downloadBatch(list, category) {
  if (!list?.length || !period.value) return
  downloadingPdf.value = category
  downloadProgressText.value = `生成中 (0/${list.length})`
  const isRent = category === 'RENT'
  const catLabel = isRent ? '租金' : '物业管理费'
  const placement = isRent ? rentSeal.value : propertySeal.value
  try {
    const items = list.map((n) => ({
      fileName: `${monthLabel.value}_${n.tenantName || n.noticeNo}_${catLabel}缴费通知单`,
      html: leaseNoticeHtml(period.value, n, placement)
    }))
    await downloadNoticesAsSeparatePdfsZip({
      items,
      css: LEASE_NOTICE_CSS,
      zipName: `${monthLabel.value}_全部${catLabel}缴费通知单_${list.length}份`,
      onProgress: (done, total) => { downloadProgressText.value = `生成中 (${done}/${total})` }
    })
    ElMessage.success(`已打包下载 ${list.length} 份独立${catLabel}通知单 PDF`)
  } catch (e) {
    ElMessage.error(e?.message || '打包下载失败，请重试')
  } finally {
    downloadingPdf.value = ''
  }
}

const paymentDialog = reactive({ visible: false, notice: null })
const invoiceDialog = reactive({ visible: false, notice: null })
function payStatusMeta(row) {
  if (!row) return { code: 0, label: '未缴费', shortLabel: '未缴', type: 'info' }
  const rec = row.receivedAmount != null ? Number(row.receivedAmount) : null
  const due = row.totalDue != null ? Number(row.totalDue) : null
  if (rec != null && rec > 0 && due != null && (due - rec) >= 0.01) {
    return { code: 2, label: '部分缴费', shortLabel: '部分缴', type: 'warning' }
  }
  const st = Number(row.paymentStatus)
  if (st === 2) return { code: 2, label: '部分缴费', shortLabel: '部分缴', type: 'warning' }
  if (st === 1) return { code: 1, label: '已缴费', shortLabel: '已缴', type: 'success' }
  return { code: 0, label: '未缴费', shortLabel: '未缴', type: 'info' }
}
function noticeRowClass(row) {
  if (Number(row.invoiceStatus) === 1) return 'notice-invoice-issued'
  const st = payStatusMeta(row).code
  if (st === 1) return 'notice-payment-paid'
  if (st === 2) return 'notice-payment-partial'
  return ''
}
function openPayment(row) { paymentDialog.notice = row; paymentDialog.visible = true }
function paymentSaved({ id, paymentStatus, receivedAmount }) {
  const row = notices.value.find((n) => String(n.id) === String(id))
  if (row) {
    row.paymentStatus = paymentStatus
    if (receivedAmount !== undefined) row.receivedAmount = receivedAmount
  }
}
function openInvoice(row) { invoiceDialog.notice = row; invoiceDialog.visible = true }
function invoiceSaved({ id, invoiceStatus }) {
  const row = notices.value.find((n) => String(n.id) === String(id))
  if (row) row.invoiceStatus = invoiceStatus
}

function deleteHint() {
  return locked.value
    ? '本期已确认出账：删除通知单会同时删除它生成的未收款账单（已收过款的会被拦下）。'
    : '删掉的通知单点击「重新生成通知单」时会按合同台账重新出现。'
}

async function afterDelete(r) {
  ElMessage.success(`已删除 ${r?.deleted ?? 0} 张通知单${r?.bills ? `，并删除 ${r.bills} 张账单` : ''}`)
  await load()
  rentTable.value?.clearSelection()
  propertyTable.value?.clearSelection()
}

async function deleteOne(row) {
  await ElMessageBox.confirm(`确定删除通知单「${row.noticeNo} - ${row.tenantName}」？\n${deleteHint()}`, '删除通知单', { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' })
  await afterDelete(await leaseFeeApi.deleteNotices(period.value.id, [row.id]))
}

async function deleteSelected() {
  if (!selected.value.length) return
  await ElMessageBox.confirm(`确定删除选中的 ${selected.value.length} 张通知单？\n${deleteHint()}`, '删除选中的通知单', { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' })
  await afterDelete(await leaseFeeApi.deleteNotices(period.value.id, selected.value.map((n) => n.id)))
}

async function deleteAll() {
  await ElMessageBox.prompt(
    `将删除 ${monthLabel.value} 的全部 ${notices.value.length} 张通知单，无法恢复。\n${deleteHint()}\n请输入“删除”二字确认：`,
    '一键删除全部通知单',
    { type: 'error', confirmButtonText: '全部删除', cancelButtonText: '取消', inputPattern: /^删除$/, inputErrorMessage: '请输入“删除”二字' }
  )
  await afterDelete(await leaseFeeApi.deleteAllNotices(period.value.id))
}

async function confirm() {
  await ElMessageBox.confirm('确认出账后，租金与物业管理费将分别生成财务账单并冻结本月数据。确定继续？', '确认出账', { type: 'warning' })
  const r = await leaseFeeApi.confirm(period.value.id)
  ElMessage.success(`已确认出账：生成账单 ${r.inserted} 张${r.skipped ? `（跳过 ${r.skipped} 张）` : ''}`)
  await load()
}

async function revoke() {
  await ElMessageBox.confirm('撤销确认将删除未收款的关联账单并解除本月冻结。确定继续？', '撤销确认', { type: 'warning' })
  await leaseFeeApi.revoke(period.value.id)
  ElMessage.success('已撤销确认')
  await load()
}

async function exportExcel() {
  const res = await leaseFeeApi.export(period.value.id)
  downloadBlob(res, `${period.value.period}租金与物业管理费明细表.xlsx`)
}

function tenantSummary({ columns, data }) {
  const sum = (f) => data.reduce((s, r) => s + Number(f(r) || 0), 0)
  return columns.map((col, i) => {
    if (i === 0) return '合计'
    switch (col.label) {
      case '计租面积(㎡)': return num(sum((r) => r.leaseArea))
      case '应付租金(元)': return '¥' + money(sum((r) => r.rentDue))
      case '应付物业管理费(元)': return '¥' + money(sum((r) => r.propertyDue))
      case '应付合计(元)': return '¥' + money(sum((r) => r.totalDue))
      default: return ''
    }
  })
}

function noticeSummary({ columns, data }) {
  const sum = (f) => data.reduce((s, r) => s + Number(f(r) || 0), 0)
  const hasReceived = data.some((r) => r.receivedAmount != null)
  return columns.map((col, i) => {
    if (i === 1) return '合计'
    switch (col.label) {
      case '标准租金':
      case '标准物业费': return '¥' + money(sum((r) => r.standardAmount))
      case '费用小计': return '¥' + money(sum((r) => r.subtotal))
      case '本期应收合计': return '¥' + money(sum((r) => r.totalDue))
      case '实收': return hasReceived ? '¥' + money(sum((r) => r.receivedAmount)) : '-'
      default: return ''
    }
  })
}
</script>

<style scoped>
.detail-head { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.detail-head h3 { margin: 0; font-size: 16px; }
.gen-time { font-size: 12px; color: var(--el-text-color-secondary); }
.payee-bar { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr)); gap: 12px; margin-bottom: 12px; }
.payee-card { padding: 10px 14px; border-radius: 8px; border: 1px solid var(--el-border-color-lighter); background: var(--el-fill-color-blank); }
.payee-card.rent { border-left: 4px solid var(--el-color-primary); }
.payee-card.property { border-left: 4px solid var(--el-color-success); }
.payee-head { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; flex-wrap: wrap; }
.payee-acc { font-size: 12px; color: var(--el-text-color-secondary); white-space: pre-wrap; line-height: 1.5; }
.summary-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; margin-bottom: 12px; }
.summary-item { padding: 10px 14px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; display: flex; flex-direction: column; gap: 4px; background: var(--el-fill-color-blank); }
.summary-item span { font-size: 12px; color: var(--el-text-color-secondary); }
.summary-item strong { font-size: 17px; font-variant-numeric: tabular-nums; }
.summary-item.hl strong { color: var(--el-color-primary); }
.summary-item.hl-green strong { color: var(--el-color-success); }
.summary-item.total strong { color: var(--el-color-danger); }
.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; flex-wrap: wrap; }
.toolbar-tip { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 12px; }
.section-title { margin: 16px 0 8px; font-size: 14px; display: flex; align-items: center; }
.items-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.empty-tip { text-align: center; color: var(--el-text-color-secondary); padding: 18px 0; font-size: 13px; }
.muted { color: var(--el-text-color-placeholder); font-size: 12px; }
.preview-frame { width: 100%; height: 72vh; border: 1px solid var(--el-border-color); border-radius: 6px; background: #fff; }
:deep(.notice-payment-paid) td { background: var(--el-color-success-light-9) !important; }
:deep(.notice-payment-partial) td { background: var(--el-color-warning-light-9) !important; }
@keyframes rainbow-flow {
  0% { background-position: 0% 50%; }
  50% { background-position: 100% 50%; }
  100% { background-position: 0% 50%; }
}
.notice-table :deep(.el-table__body tr.notice-invoice-issued) {
  background: linear-gradient(115deg, #ffd1e8 0%, #ffe0b5 14%, #fff6a8 28%, #baf7d0 42%, #b5e4ff 56%, #d9c2ff 70%, #ffc2e2 84%, #ffd1e8 100%) !important;
  background-size: 320% 100% !important;
  animation: rainbow-flow 4.5s linear infinite !important;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.8), inset 0 -1px 0 rgba(168, 85, 247, 0.28);
}
.notice-table :deep(.el-table__body tr.notice-invoice-issued > td.el-table__cell),
.notice-table :deep(.el-table__body tr.notice-invoice-issued.hover-row > td.el-table__cell),
.notice-table :deep(.el-table__body tr.notice-invoice-issued:hover > td.el-table__cell) {
  background: transparent !important;
  color: #111827;
}
.notice-table :deep(.el-table__body tr.notice-invoice-issued > td.el-table-fixed-column--right) {
  background: linear-gradient(115deg, rgba(255, 209, 232, 0.96) 0%, rgba(255, 246, 168, 0.96) 25%, rgba(186, 247, 208, 0.96) 50%, rgba(181, 228, 255, 0.96) 75%, rgba(217, 194, 255, 0.96) 100%) !important;
  background-size: 320% 100% !important;
  animation: rainbow-flow 4.5s linear infinite !important;
}
.rainbow-badge {
  display: inline-flex; align-items: center; justify-content: center;
  padding: 2px 9px; border-radius: 999px; font-size: 12px; font-weight: 700; color: #fff;
  background: linear-gradient(115deg, #ff4d8d, #ff9900, #10b981, #3b82f6, #8b5cf6, #ec4899);
  background-size: 260% 100%;
  animation: rainbow-flow 3.6s linear infinite;
  box-shadow: 0 2px 8px rgba(139, 92, 246, 0.35);
}
.invoice-btn { color: #9333ea !important; font-weight: 600; }
.invoice-btn:hover { color: #db2777 !important; }
.seal-dot { display: inline-block; width: 7px; height: 7px; border-radius: 50%; background: #dc2626; margin-right: 6px; }
.seal-drop-item { display: flex; align-items: center; gap: 8px; }
.seal-drop-img { width: 22px; height: 18px; object-fit: contain; }
.header-opt-row { display: flex; justify-content: space-between; align-items: center; gap: 12px; width: 100%; }
.header-scope-tip { margin-top: 4px; font-size: 12px; line-height: 1.5; color: var(--el-text-color-secondary); }
.received-ok { color: #059669; font-weight: 700; font-variant-numeric: tabular-nums; }
.received-diff { color: #dc2626; font-weight: 700; font-variant-numeric: tabular-nums; text-decoration: underline dotted; }
.cal-toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; flex-wrap: wrap; }
.cal-summary { margin-left: auto; font-size: 13px; color: var(--el-text-color-regular); }
</style>
