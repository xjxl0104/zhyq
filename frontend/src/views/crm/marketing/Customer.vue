<template>
  <div class="page-container mkt-page">
    <div class="search-bar">
      <el-form :inline="true" :model="query">
        <el-form-item label="名称/手机"><el-input v-model="query.keyword" clearable style="width: 180px" /></el-form-item>
        <el-form-item label="评级">
          <el-select v-model="query.grade" placeholder="全部" clearable style="width: 100px">
            <el-option v-for="g in ['A','B','C','D']" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="仅有推荐人">
          <el-switch v-model="query.referredOnly" :active-value="1" :inactive-value="null" />
        </el-form-item>
        <el-form-item label="已填需求待分配"><el-switch v-model="query.awaitingQuoteDispatch" @change="search" /></el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="table-card">
      <div class="toolbar">
        <el-button v-if="canEdit" type="primary" @click="creationVisible = true">新增客户</el-button>
        <el-button type="success" plain @click="openPrepayOverview">💧 STD-10 预付7天资金池监控</el-button>
        <span class="hint">七阶标准流转：0%建档防撞 → 20%选S/A仓 → 40%脱敏询价 → 60%P0核价 → 75%折价仓主审 → 85%主签收押 → 100%签约解密。</span>
        <el-button v-if="canViewProtection" type="warning" plain @click="openProtection">查看竞争保护白名单</el-button>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="name" label="客户 / 品牌 / 联系方式" min-width="180">
          <template #default="{ row }"><el-button link type="primary" @click="openDetail(row)">{{ row.name }}</el-button><div class="project-note">{{ row.contact || '联系人未填写' }} · {{ row.phone || '电话未填写' }}</div><div class="project-note">{{ projectLabel(row.projectId) }}</div></template>
        </el-table-column>
        <el-table-column :label="isDirectMode ? '直营负责人(D/M)' : '推荐来源'" width="145">
          <template #default="{ row }">
            <template v-if="row.referrerName || row.referrerId">
              <div>{{ row.referrerName || `#${row.referrerId}` }}</div>
              <el-tag v-if="row.referrerGrade" size="small" :type="row.referrerTrack === 'INT_M' ? 'primary' : 'success'" effect="plain">
                {{ row.referrerGrade }} · {{ row.referrerTrack === 'INT_M' ? '直营经理' : '直营业务' }}
              </el-tag>
            </template>
            <el-tag v-else type="success" size="small" effect="plain">公海可重报</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="isDirectMode" label="S1~S6 动作计件进度" min-width="200">
          <template #default="{ row }">
            <div v-if="row.actionStages && row.actionStages.length" style="display:flex;gap:4px;flex-wrap:wrap">
              <el-tag v-for="(st, idx) in row.actionStages" :key="idx" size="small"
                      :type="st.auditStatus === 'APPROVED' ? 'success' : (st.auditStatus === 'PENDING_M_AUDIT' ? 'warning' : 'info')">
                {{ st.stageCode }}<span v-if="st.count > 1">×{{ st.count }}</span>
              </el-tag>
            </div>
            <span v-else class="muted">尚未提报动作</span>
            <div style="margin-top:4px">
              <el-button link type="primary" size="small" @click="goDirectActions(row)">+ 提报/查看 S1~S6 动作</el-button>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="评级" width="65" align="center">
          <template #default="{ row }"><el-tag v-if="row.grade" :type="gradeType(row.grade)">{{ row.grade }}</el-tag><span v-else>—</span></template>
        </el-table-column>
        <el-table-column label="客户状态" width="100">
          <template #default="{ row }"><el-tag :type="statusType(row.status)">{{ STATUS[row.status] || row.status }}</el-tag><div class="project-note">{{ BIZ[row.bizLine] || '业务待确认' }} · {{ SIGN[row.signMode] || '默认签约' }}</div></template>
        </el-table-column>
        <el-table-column label="归属锁定" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.referrerId == null && (!row.lockStatus || row.lockStatus === 4)" type="success" size="small" effect="plain">公海可重报</el-tag>
            <el-tag v-else-if="row.lockStatus" :type="lockType(row.lockStatus)" size="small">{{ LOCK[row.lockStatus] }}</el-tag>
            <span v-else class="muted">未锁定</span>
            <div v-if="[1, 2].includes(row.lockStatus) && row.lockDaysLeft != null" class="project-note">剩余 {{ row.lockDaysLeft }} 天</div>
          </template>
        </el-table-column>
        <el-table-column label="云仓承接" min-width="170">
          <template #default="{ row }">
            <div>{{ row.assignedWarehouseName || '尚未分派' }}</div>
            <div class="project-note">{{ ASSIGN[row.warehouseAssignmentStatus || 0] }}</div>
            <div v-if="row.rebateUnitPrice != null" class="project-note">返点：{{ Number(row.rebateUnitPrice).toFixed(3) }} 元/单{{ row.rebateConfirmedAt ? '（已确认）' : '（待确认）' }}</div>
            <div v-if="row.intendedWarehouseName" class="project-note">意向：{{ row.intendedWarehouseName }}</div>
          </template>
        </el-table-column>
        <el-table-column label="伙伴可见进度" min-width="180">
          <template #default="{ row }"><el-progress :percentage="progressPercent(row)" :stroke-width="8" /><div class="project-note">{{ row.publicProgress || '待更新进度' }}</div></template>
        </el-table-column>
        <el-table-column label="操作" :width="canDelete ? 365 : 310" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.bizLine !== 1" link type="warning" @click="openSkuCredit(row)">SKU/授信</el-button>
            <el-button v-if="row.bizLine !== 1" link type="success" @click="openPrepay(row)">预付水池</el-button>
            <el-button v-if="row.bizLine !== 1" link type="primary" @click="openPricing(row)">按单绩效</el-button>
            <el-button link type="primary" @click="openProgress(row)">更新进度</el-button>
            <el-dropdown trigger="click" @command="handleMore($event, row)">
              <el-button link type="primary" class="more-action">更多</el-button>
              <template #dropdown><el-dropdown-menu><el-dropdown-item command="assign">分派云仓</el-dropdown-item><el-dropdown-item command="lock">锁定归属</el-dropdown-item><el-dropdown-item command="grade" divided>客户评级</el-dropdown-item><el-dropdown-item command="creditCode">补填信用代码</el-dropdown-item><el-dropdown-item command="location">登记坐标</el-dropdown-item><el-dropdown-item command="referrer">设置推荐人</el-dropdown-item><el-dropdown-item command="sign">签约方式</el-dropdown-item><el-dropdown-item v-if="canEdit && row.status === 1" command="lose" divided>标记流失</el-dropdown-item><el-dropdown-item v-if="canEdit && row.status === 3" command="restore" divided>恢复跟进</el-dropdown-item></el-dropdown-menu></template>
            </el-dropdown>
            <el-button v-if="canDelete" link type="danger" :disabled="removal.busy" @click="openDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" @change="load" />
    </div>

    <CustomerPricingDrawer v-model="pricing.visible" :customer="pricing.row" />
    <CustomerPrepayPoolDrawer v-model="prepay.visible" :customer="prepay.row" :project-id="projectStore.currentProjectId" />
    <CustomerSkuAsnCreditDrawer v-model="skuCredit.visible" :customer="skuCredit.row" :project-id="projectStore.currentProjectId" />
    <CustomerCreateDialog v-model="creationVisible" @created="load" />
    <el-drawer v-model="detail.visible" :title="detail.row?.name || '客户详情'" size="min(680px, 94vw)">
      <div v-loading="detail.loading">
        <el-alert v-if="detail.error" :title="detail.error" type="error" :closable="false" />
        <template v-if="detail.row">
          <el-descriptions :column="1" border class="mb">
            <el-descriptions-item label="客户 / 店铺">{{ detail.row.name }}</el-descriptions-item>
            <el-descriptions-item label="品牌名称">{{ detail.row.brandName || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="联系人">{{ detail.row.contact || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="联系手机">{{ detail.row.phone || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="统一社会信用代码">
              <span>{{ detail.row.creditCode || '未填写（发起询价 / 签约前补填）' }}</span>
              <el-button v-if="canEdit" link type="primary" style="margin-left: 10px" @click="openCreditCode(detail.row)">
                {{ detail.row.creditCode ? '更正' : '立即补填' }}
              </el-button>
            </el-descriptions-item>
            <el-descriptions-item label="推荐伙伴">{{ detail.row.referrerName || '园区直接客户' }}</el-descriptions-item>
            <el-descriptions-item label="需求类型">{{ SERVICE[detail.row.serviceType] || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="意向云仓">{{ detail.row.intendedWarehouseName || '不限' }}</el-descriptions-item>
            <el-descriptions-item label="承接云仓">{{ detail.row.assignedWarehouseName || '尚未分派' }}（{{ ASSIGN[detail.row.warehouseAssignmentStatus || 0] }}）</el-descriptions-item>
            <el-descriptions-item v-if="detail.row.rebateUnitPrice != null" label="平台服务费（返点）">
              {{ detail.row.rebatePolicyLabel || detail.row.rebatePolicyType }} · <b>{{ Number(detail.row.rebateUnitPrice).toFixed(3) }} 元/单</b>
              <el-tag size="small" :type="detail.row.rebateConfirmedAt ? 'success' : 'warning'" style="margin-left:8px">{{ detail.row.rebateConfirmedAt ? '云仓已确认' : '待云仓确认' }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="需求">{{ detail.row.demand || '未填写' }}</el-descriptions-item>
          </el-descriptions>
          <CustomerRequirements :model-value="detail.row.requirements || {}" :quote-requirements="detail.row.quoteIntake?.requirements || null" readonly />
          <CustomerQuotePanel v-if="detail.visible && (detail.row.projectId || projectStore.currentProjectId)" :key="`${detail.row.projectId || projectStore.currentProjectId}/${detail.row.id}`"
            :customer-id="detail.row.id" :project-id="detail.row.projectId || projectStore.currentProjectId" :project-name="projectLabel(detail.row.projectId || projectStore.currentProjectId)" :can-edit="canEdit"
            :assignment-status="detail.row.warehouseAssignmentStatus || 0" :can-assign="canEdit && detail.row.status === 1 && detail.row.serviceType !== 4"
            @assign="openAssignment(detail.row,$event)" @project-confirmed="openDetail(detail.row)" />
          <el-descriptions :column="1" border style="margin-top:12px"><el-descriptions-item label="备注">{{ detail.row.remark || '未填写' }}</el-descriptions-item></el-descriptions>
          <div class="detail-progress"><h4>当前跟进进度</h4><el-progress :percentage="progressPercent(detail.row)" :stroke-width="12" /><p>{{ detail.row.publicProgress || '暂无进度说明' }}</p></div>
          <CustomerProgressHistory :items="detail.row.progressHistory || []" :has-more="detail.row.progressHistoryHasMore" />
        </template>
      </div>
    </el-drawer>

    <el-dialog v-model="removal.visible" title="删除推荐客户" width="min(460px, 92vw)" :close-on-click-modal="false" :close-on-press-escape="!removal.busy" :show-close="!removal.busy">
      <p class="delete-target">确认删除客户「{{ removal.row?.name }}」？</p>
      <p class="delete-note">删除后将从客户列表移除并释放推荐锁定，操作记录保留。已终止且无实际业务的合同不影响删除；仍有未结束合同、账单、业务订单或未作废绩效时需保留客户档案。</p>
      <el-alert v-if="removal.error" :title="removal.error" type="error" :closable="false" show-icon />
      <template #footer>
        <el-button :disabled="removal.busy" @click="removal.visible = false">取消</el-button>
        <el-button type="danger" :loading="removal.busy" @click="submitDelete">确认删除</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="assignment.visible" title="分派承接云仓" width="min(560px, 94vw)" @close="stopAdvicePoll">
      <el-alert type="info" :closable="false" title="分派后商家需要查看并确认平台服务费（返点）后再确认承接；确认后该返点将锁定为总绩效单价（不可手动调整）。" />
      <el-form label-width="115px" style="margin-top:20px">
        <el-form-item label="承接云仓" required><el-select v-model="assignment.warehouseId" filterable placeholder="选择已启用云仓" style="width:100%"><el-option v-for="w in warehouses" :key="w.id" :value="w.id" :label="w.name" /></el-select></el-form-item>
        <el-form-item label="平台服务费确认" required>
          <el-radio-group v-model="assignment.rebatePolicyType" class="rebate-radio-group">
            <el-radio value="BULK_5000">一、日均 5000 单及以上（大批量订单），返点 0.10 元/单</el-radio>
            <el-radio value="STANDARD">二、日均 5000 单以下（非批量订单），返点 0.15 元/单</el-radio>
            <el-radio value="STRATEGIC">三、战略客户返点一客一议</el-radio>
          </el-radio-group>
          <div v-if="assignment.rebatePolicyType === 'STRATEGIC'" class="rebate-custom-input">
            <el-input-number v-model="assignment.rebateUnitPrice" :min="0.023" :max="999999" :step="0.001" :precision="3" :controls="false" placeholder="填写一客一议返点单价" style="width:180px" />
            <span class="hint">元/单（最低 0.023 元/单，最多 3 位小数）</span>
          </div>
          <div class="project-note">依据《基准所报价收费表》点选返点并推送至承接云仓商家。</div>
        </el-form-item>
        <template v-if="assignment.manualMessage">
          <el-alert type="warning" :closable="false" :title="assignment.manualMessage" style="margin-bottom: 8px">
            <template v-if="['failed', 'waiting'].includes(assignment.adviceStatus) && assignment.projectId" #default>
              <el-button size="small" type="primary" plain :loading="assignment.retryingAdvice" style="margin-top: 6px" @click="retryAssignmentAdvice">
                重试 AI 评估
              </el-button>
            </template>
          </el-alert>
          <el-checkbox v-model="assignment.manualConfirmed">已核实情况，确认人工分配</el-checkbox>
        </template>
        <el-form-item :label="assignment.manualMessage ? '人工分配原因' : '分派原因'" required><el-input v-model="assignment.reason" type="textarea" :maxlength="assignment.manualMessage ? 450 : 500" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="assignment.visible = false">取消</el-button><el-button type="primary" :loading="assignment.busy" @click="assignWarehouse">确认分派</el-button></template>
    </el-dialog>
    <el-dialog v-model="progress.visible" title="更新伙伴可见进度" width="min(620px, 94vw)" :close-on-click-modal="false" :close-on-press-escape="!progress.busy" :show-close="!progress.busy">
      <el-alert type="info" :closable="false" title="此内容会展示给推荐伙伴，请填写可对外说明的进度。" />
      <div v-loading="progress.loading">
        <el-form label-width="90px" style="margin-top:20px">
          <el-form-item label="进度比例"><el-slider v-model="progress.percentage" :min="0" :max="progress.signed ? 100 : 95" :step="5" :disabled="progress.signed" show-input /></el-form-item>
          <div class="project-note">待分派 0% · 已分派 30% · 已承接 60% · 正式签约 100%；未签约最高可填写 95%。</div>
          <el-form-item label="进度说明" style="margin-top:16px"><el-input v-model="progress.summary" type="textarea" :rows="4" maxlength="500" show-word-limit /></el-form-item>
        </el-form>
        <CustomerProgressHistory :items="progress.history" :has-more="progress.hasMore" />
      </div>
      <el-alert v-if="progress.error" :title="progress.error" type="error" :closable="false" show-icon />
      <template #footer><el-button :disabled="progress.busy" @click="progress.visible = false">关闭</el-button><el-button type="primary" :loading="progress.busy" :disabled="progress.loading || !progress.ready" @click="saveProgress">发布进度</el-button></template>
    </el-dialog>
    <!-- 评级 -->
    <el-dialog v-model="grade.visible" title="客户评级" width="460px">
      <el-alert v-if="grade.suggest" type="info" :closable="false" class="mb">
        系统建议:<b>{{ grade.suggest.grade }}</b>({{ grade.suggest.basis }})
      </el-alert>
      <el-form label-width="80px">
        <el-form-item label="评级">
          <el-radio-group v-model="grade.value"><el-radio v-for="g in ['A','B','C','D']" :key="g" :value="g">{{ g }}</el-radio></el-radio-group>
        </el-form-item>
        <el-form-item label="依据" required><el-input v-model="grade.reason" type="textarea" placeholder="专员确认依据,写入审计" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="grade.visible = false">取消</el-button><el-button type="primary" @click="submitGrade">确定</el-button></template>
    </el-dialog>

    <el-dialog v-model="location.visible" title="登记客户地址坐标" width="min(720px, 94vw)" :close-on-click-modal="false">
      <el-alert type="info" :closable="false" class="mb">
        业务员提交现场拜访或实地看仓时，系统按这里的坐标核对实时定位是否在 500 米以内。请在地图上选择客户实际经营地址。
      </el-alert>
      <el-form label-width="90px">
        <el-form-item label="当前坐标">
          <span v-if="location.current && location.current.longitude != null">{{ Number(location.current.longitude).toFixed(6) }}, {{ Number(location.current.latitude).toFixed(6) }}</span>
          <span v-else>尚未登记，该客户的现场动作暂不能提交</span>
        </el-form-item>
        <el-form-item label="地图选点">
          <AmapLocationPicker v-model:lng="location.lng" v-model:lat="location.lat" v-model:address="location.address" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="location.visible = false">取消</el-button>
        <el-button type="primary" :loading="location.busy" :disabled="location.lng == null || location.lat == null" @click="submitLocation">保存坐标</el-button>
      </template>
    </el-dialog>

    <!-- 推荐人 -->
    <el-dialog v-model="referrer.visible" title="设置推荐伙伴" width="460px">
      <el-form label-width="90px">
        <el-form-item label="伙伴邀请码" required><el-input v-model="referrer.inviteCode" maxlength="8" placeholder="8 位邀请码" /></el-form-item>
        <el-form-item label="原因"><el-input v-model="referrer.reason" type="textarea" placeholder="补归因原因(可选)" /></el-form-item>
      </el-form>
      <p class="hint">归因规则:先到先得;已有推荐人时改动会写审计。</p>
      <template #footer><el-button @click="referrer.visible = false">取消</el-button><el-button type="primary" @click="submitReferrer">确定</el-button></template>
    </el-dialog>

    <!-- 签约方式 -->
    <el-dialog v-model="sign.visible" title="签约方式" width="460px">
      <el-radio-group v-model="sign.value" style="display: flex; flex-direction: column; align-items: flex-start; gap: 10px">
        <el-radio :value="1">园区主签（客户 ↔ 园区，园区付云仓）</el-radio>
        <el-radio :value="2">云仓直签（客户推给租户后，租户直接与客户签约）</el-radio>
      </el-radio-group>
      <p class="hint">客户已有生效合同时不允许更改；起草新合同时也可按需选择签约方式。</p>
      <template #footer><el-button @click="sign.visible = false">取消</el-button><el-button type="primary" @click="submitSign">确定</el-button></template>
    </el-dialog>

    <!-- 锁定 -->
    <el-drawer v-model="lock.visible" :title="`锁定 · ${lock.row?.name || ''}`" size="min(520px, 94vw)">
      <el-alert class="mb" title="推荐后锁定 90 天，签约成交后归属长期有效。" type="info" :closable="false" />
      <template v-if="lock.data">
        <el-descriptions :column="1" border>
          <el-descriptions-item label="状态">
            {{ LOCK[lock.data.status] }}
            <el-tag v-if="lock.row?.referrerId == null && lock.data.status === 4" type="success" size="small" effect="plain" style="margin-left: 8px">公海可重报</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="伙伴">#{{ lock.data.promoterId }}</el-descriptions-item>
          <el-descriptions-item label="锁定截止">{{ lock.data.status === 3 ? '长期有效' : (lock.data.lockUntil || '-') }}</el-descriptions-item>
        </el-descriptions>
        <div class="lock-actions">
          <el-button v-if="[1, 2].includes(lock.data.status)" type="warning" @click="lockReason('releaseLock', '释放到公海')">释放</el-button>
          <el-button v-if="[1, 2].includes(lock.data.status)" @click="lockTransfer">转移给其他伙伴</el-button>
        </div>
      </template>
      <template v-if="!lock.data || lock.data.status === 4">
        <el-empty :description="lock.data ? '该客户已释放回公海，可重新代伙伴报备' : '当前处于公海，无有效锁定（公海可重报）'">
          <div class="prelock-form">
            <PromoterSelect v-model="lock.newPromoterId" placeholder="搜索报备伙伴（姓名/手机/邀请码）" style="width: min(300px, 100%)" />
            <el-button type="primary" @click="lockPrelock">代伙伴报备(锁定 90 天)</el-button>
          </div>
        </el-empty>
      </template>
    </el-drawer>

    <el-dialog v-model="transferLockDialog.visible" title="转移客户锁定" width="min(480px, 92vw)">
      <el-form label-width="90px">
        <el-form-item label="目标伙伴" required>
          <PromoterSelect v-model="transferLockDialog.toPromoterId" :exclude-id="lock.data?.promoterId" placeholder="搜索目标伙伴姓名、手机号或邀请码" />
        </el-form-item>
        <el-form-item label="转移原因" required>
          <el-input v-model="transferLockDialog.reason" type="textarea" :rows="3" maxlength="200" show-word-limit placeholder="必填，写入审计日志" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="transferLockDialog.busy" @click="transferLockDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="transferLockDialog.busy" @click="submitLockTransfer">确认转移</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="protection.visible" title="竞争保护白名单" size="720px">
      <el-alert type="warning" :closable="false" show-icon class="mb"
        title="名单包含加盟云仓的商业机密，仅园区管理员可查看；系统加密保存名单，并仅用于保护冲突校验。" />
      <div class="protection-toolbar">
        <el-select v-model="protection.warehouseId" clearable filterable placeholder="全部云仓" style="width: 260px" @change="protection.pageNo=1;loadProtection()">
          <el-option v-for="w in protection.warehouses" :key="w.id" :value="w.id" :label="`${w.code} ${w.name}`" />
        </el-select>
        <el-button :loading="protection.loading" @click="loadProtection">刷新</el-button>
      </div>
      <el-alert v-if="protection.error" :title="protection.error" type="error" :closable="false" show-icon class="mb" />
      <el-table :data="protection.rows" v-loading="protection.loading" border stripe>
        <el-table-column prop="warehouseName" label="加盟云仓" min-width="180">
          <template #default="{row}"><div>{{ row.warehouseName }}</div><div class="project-note">{{ row.warehouseCode }}</div></template>
        </el-table-column>
        <el-table-column prop="name" label="受保护的品牌 / 公司" min-width="220" show-overflow-tooltip />
        <el-table-column prop="createTime" label="加入时间" width="170" />
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
        :total="protection.total" v-model:current-page="protection.pageNo"
        v-model:page-size="protection.pageSize" :page-sizes="[10,20,50]" @change="loadProtection" />
    </el-drawer>
  </div>
</template>

<script setup>
import { hasPermission } from '@/utils/permission'
const canEdit=hasPermission('crm:marketing:customer:edit')

import { reactive, ref, onMounted, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mktCompetitionProtectionApi, mktCustomerApi, mktWarehouseApi } from '@/api/marketing'
import { useProjectStore } from '@/stores/project'
import CustomerPricingDrawer from './CustomerPricingDrawer.vue'
import CustomerPrepayPoolDrawer from './CustomerPrepayPoolDrawer.vue'
import CustomerSkuAsnCreditDrawer from './CustomerSkuAsnCreditDrawer.vue'
import CustomerCreateDialog from './CustomerCreateDialog.vue'
import CustomerRequirements from './CustomerRequirements.vue'
import CustomerQuotePanel from './CustomerQuotePanel.vue'
import { quoteApi } from '@/api/warehouseQuotes'
import CustomerProgressHistory from './CustomerProgressHistory.vue'
import PromoterSelect from './PromoterSelect.vue'
import AmapLocationPicker from '@/views/crm/AmapLocationPicker.vue'
import { marketingV3Api } from '@/api/marketingV3'

const projectStore = useProjectStore()
let route = null
let router = null
try { route = useRoute(); router = useRouter() } catch { route = null; router = null }
const isDirectMode = computed(() => route?.meta?.trackMode === 'direct')
const isExternalMode = computed(() => route?.meta?.trackMode === 'external')
function goDirectActions(row) {
  if (!router) return
  router.push({
    path: '/crm/marketing/direct-mgmt',
    query: { tab: 'actions', customerId: row.id, promoterId: row.referrerId || '' }
  })
}
const creationVisible = ref(false)
const SERVICE = { 1:'仓储', 2:'一件代发', 3:'仓配一体', 4:'园区入驻' }
const progressPercent = row => Math.min(100, Math.max(0, Number(row.progressPercentage) || (row.status === 2 ? 100 : 0)))
const detail = reactive({ visible:false, row:null, loading:false, error:'' })
let detailRequest = 0
async function openDetail(row) {
  const request = ++detailRequest
  Object.assign(detail, { visible:true, row:null, loading:true, error:'' })
  try { const data = await mktCustomerApi.get(row.id); if (request === detailRequest) detail.row = data }
  catch (e) { if (request === detailRequest) detail.error = e?.message || '客户资料读取失败' }
  finally { if (request === detailRequest) detail.loading = false }
}
const canDelete = computed(() => hasPermission('ROLE_admin'))
const canViewProtection = computed(() => hasPermission('ROLE_admin'))
const removal = reactive({ visible: false, row: null, busy: false, error: '' })
function openDelete(row) {
  if (!hasPermission('ROLE_admin') || removal.busy) return
  Object.assign(removal, { visible: true, row: { id: row.id, name: row.name }, error: '' })
}
async function submitDelete() {
  if (!hasPermission('ROLE_admin') || !removal.visible || !removal.row || removal.busy) return
  const id = removal.row.id
  removal.busy = true
  removal.error = ''
  try {
    await mktCustomerApi.remove(id)
    removal.visible = false
    if (lock.row?.id === id) lock.visible = false
    if (pricing.row?.id === id) pricing.visible = false
    if (list.value.length === 1 && query.pageNo > 1) query.pageNo -= 1
    ElMessage.success('客户已删除')
    await load()
  } catch (error) {
    removal.error = error?.message || '删除失败，请稍后重试'
  } finally { removal.busy = false }
}
const projectLabel = id => id == null ? '待分配园区' : (projectStore.projects.find(p => String(p.id) === String(id))?.name || `园区 #${id}`)
const ASSIGN = {0:'待分派',1:'待商家确认',2:'已承接',3:'已拒绝'}
const warehouses = ref([])
const protection = reactive({ visible:false, loading:false, error:'', rows:[], total:0, pageNo:1, pageSize:20, warehouseId:null, warehouses:[] })
async function openProtection() {
  if (!canViewProtection.value) return
  protection.visible = true; protection.error = ''
  try {
    const rows = (await mktWarehouseApi.page({ pageNo:1, pageSize:200 })).records
    protection.warehouses = rows.filter(w => w.projectId == null || String(w.projectId) === String(projectStore.currentProjectId))
  }
  catch (error) { protection.error = error?.message || '云仓列表读取失败' }
  await loadProtection()
}
async function loadProtection() {
  if (!canViewProtection.value || !protection.visible) return
  protection.loading = true; protection.error = ''
  try {
    const result = await mktCompetitionProtectionApi.page({
      pageNo: protection.pageNo, pageSize: protection.pageSize,
      warehouseId: protection.warehouseId || undefined
    })
    protection.rows = result.records; protection.total = result.total
  } catch (error) { protection.error = error?.message || '白名单读取失败，请重试' }
  finally { protection.loading = false }
}
const assignment = reactive({visible:false,id:null,projectId:null,warehouseId:null,rebatePolicyType:'STANDARD',rebateUnitPrice:null,reason:'',busy:false,manualMessage:'',manualConfirmed:false,adviceStatus:'',retryingAdvice:false})
const progress = reactive({visible:false,id:null,summary:'',percentage:0,history:[],hasMore:false,signed:false,busy:false,loading:false,ready:false,error:''})
let advicePollTimer = null
function stopAdvicePoll() { if (advicePollTimer) { clearTimeout(advicePollTimer); advicePollTimer = null } }
async function openAssignment(row, selectedWarehouseId) {
  stopAdvicePoll()
  let manualMessage=''
  let adviceStatus=''
  if(row.referrerId && !row.assignedWarehouseId) {
    if(!row.projectId) return ElMessage.warning('请在客户详情确认归属园区后再分配')
    const intake=await quoteApi.intake(row.id,row.projectId)
    if(!intake.submittedAt) return ElMessage.warning('请先完成该客户的详细报价需求')
    const report=await quoteApi.advice(row.id,row.projectId)
    adviceStatus = report?.status || ''
    if(report.status==='pending') return ElMessage.warning('报价评估正在进行，请在客户详情查看报告后再分配')
    if(report.status!=='ready') manualMessage=report.message || '当前没有可用比价结论，请确认人工分配依据'
  }
  const rows = await mktWarehouseApi.online()
  warehouses.value = rows.filter(w=>row.projectId == null || w.projectId == null || String(w.projectId) === String(row.projectId))
  Object.assign(assignment,{visible:true,id:row.id,projectId:row.projectId || null,warehouseId:selectedWarehouseId || row.assignedWarehouseId || row.intendedWarehouseId,rebatePolicyType:row.rebatePolicyType || 'STANDARD',rebateUnitPrice:row.rebatePolicyType === 'STRATEGIC' && row.rebateUnitPrice != null ? Number(row.rebateUnitPrice) : null,reason:'',busy:false,manualMessage,manualConfirmed:false,adviceStatus,retryingAdvice:false})
}
async function retryAssignmentAdvice() {
  if (!assignment.id || !assignment.projectId || assignment.retryingAdvice) return
  stopAdvicePoll()
  assignment.retryingAdvice = true
  const targetId = assignment.id
  const targetProjectId = assignment.projectId
  try {
    const report = await quoteApi.retry(targetId, targetProjectId)
    if (!assignment.visible || assignment.id !== targetId) return
    applyAssignmentAdvice(report)
    if (report?.status === 'pending') {
      ElMessage.info('已重新发起 AI 评估，正在生成结果…')
      pollAssignmentAdvice(targetId, targetProjectId, 12)
    }
  } catch (e) {
    ElMessage.error(e?.message || '重试 AI 评估失败')
  } finally {
    assignment.retryingAdvice = false
  }
}
function applyAssignmentAdvice(report) {
  const status = report?.status || ''
  assignment.adviceStatus = status
  if (status === 'ready') {
    assignment.manualMessage = ''
    assignment.manualConfirmed = false
    ElMessage.success('AI 评估已完成')
  } else {
    assignment.manualMessage = report?.message || '当前没有可用比价结论，请确认人工分配依据'
  }
}
function pollAssignmentAdvice(customerId, projectId, remain) {
  if (remain <= 0 || !assignment.visible || assignment.id !== customerId) return
  advicePollTimer = setTimeout(async () => {
    try {
      const report = await quoteApi.advice(customerId, projectId)
      if (!assignment.visible || assignment.id !== customerId) return
      applyAssignmentAdvice(report)
      if (report?.status === 'pending') pollAssignmentAdvice(customerId, projectId, remain - 1)
    } catch {
      // 忽略瞬时轮询错误
    }
  }, 2500)
}
async function assignWarehouse() {
  if (!assignment.warehouseId || !assignment.reason.trim()) return ElMessage.error('请选择云仓并填写分派原因')
  if (!assignment.rebatePolicyType) return ElMessage.error('请选择平台服务费（返点）政策')
  if (assignment.rebatePolicyType === 'STRATEGIC' && !(Number(assignment.rebateUnitPrice) >= 0.023)) {
    return ElMessage.error('战略客户请填写不低于 0.023 元/单的返点单价')
  }
  if(assignment.manualMessage && !assignment.manualConfirmed) return ElMessage.warning('请核实报价缺项并确认人工分配')
  assignment.busy = true
  try {
    const rebateUnitPrice = assignment.rebatePolicyType === 'BULK_5000' ? 0.1
      : assignment.rebatePolicyType === 'STANDARD' ? 0.15
      : Number(assignment.rebateUnitPrice)
    await mktCustomerApi.assignWarehouse(assignment.id,{warehouseId:assignment.warehouseId,reason:assignment.reason,manualQuoteOverride:!!assignment.manualMessage && assignment.manualConfirmed,rebatePolicyType:assignment.rebatePolicyType,rebateUnitPrice})
    assignment.visible=false; ElMessage.success('已分派并推送返点政策，等待商家确认承接'); await load(); if(detail.visible && detail.row?.id===assignment.id) await openDetail(detail.row)
  }
  finally { assignment.busy=false }
}
async function openProgress(row) {
  Object.assign(progress,{visible:true,id:row.id,summary:'',percentage:0,history:[],hasMore:false,signed:false,loading:true,ready:false,error:''})
  try {
    const current = await mktCustomerApi.get(row.id)
    if (progress.id !== row.id) return
    Object.assign(progress,{summary:current.publicProgress || '',percentage:progressPercent(current),history:current.progressHistory || [],hasMore:!!current.progressHistoryHasMore,signed:current.status === 2,ready:true})
  } catch (e) { progress.error = e?.message || '进度读取失败，请关闭后重试' }
  finally { progress.loading=false }
}
async function saveProgress() {
  if (progress.busy || progress.loading || !progress.ready) return
  if (!progress.summary.trim()) return ElMessage.error('请填写进度')
  progress.busy=true
  progress.error=''
  try {
    const id = progress.id
    await mktCustomerApi.progress(id,{summary:progress.summary.trim(),percentage:progress.percentage})
    ElMessage.success('已发布'); await load(); await openProgress({id})
    if (detail.visible && detail.row?.id === id) await openDetail({id})
  } catch (e) { progress.error = e?.message || '进度发布失败，请重试' }
  finally { progress.busy=false }
}
const BIZ = { 1: '租赁', 2: '云仓' }
const SIGN = { 1: '园区签', 2: '云仓直签' }
const LOCK = { 1: '锁定', 2: '锁定', 3: '已成交·长期有效', 4: '已释放' }
const STATUS = { 1: '跟进中', 2: '已签约', 3: '已流失' }
const statusType = (v) => ({ 1: 'primary', 2: 'success', 3: 'info' }[v] || 'info')
const gradeType = (g) => ({ A: 'danger', B: 'warning', C: '', D: 'info' }[g] || 'info')
const lockType = (s) => ({ 1: 'info', 2: 'success', 3: '' }[s] || 'info')

const loading = ref(false)
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', grade: null, referredOnly: null, awaitingQuoteDispatch:false })

async function load() {
  loading.value = true
  try {
    const params = { ...query }
    if (isDirectMode.value) params.trackFilter = 'DIRECT'
    else if (isExternalMode.value) params.trackFilter = 'EXTERNAL'
    const res = await mktCustomerApi.page(params)
    list.value = res.records; total.value = res.total
  } finally { loading.value = false }
}
if (route) {
  watch(() => route.meta?.trackMode, () => {
    query.pageNo = 1
    load()
  })
}
function search() { query.pageNo = 1; load() }
function reset() { Object.assign(query, { pageNo: 1, keyword: '', grade: null, referredOnly: null, awaitingQuoteDispatch:false }); load() }

const pricing = reactive({ visible: false, row: null })
function openPricing(row) { Object.assign(pricing, { visible: true, row }) }
const prepay = reactive({ visible: false, row: null })
function openPrepay(row) { Object.assign(prepay, { visible: true, row }) }
function openPrepayOverview() { Object.assign(prepay, { visible: true, row: null }) }
const skuCredit = reactive({ visible: false, row: null })
function openSkuCredit(row) { Object.assign(skuCredit, { visible: true, row }) }

function handleMore(action, row) {
  if (action === 'assign') return openAssignment(row)
  if (action === 'lock') return openLock(row)
  if (action === 'grade') return openGrade(row)
  if (action === 'creditCode') return openCreditCode(row)
  if (action === 'location') return openLocation(row)
  if (action === 'referrer') return openReferrer(row)
  if (action === 'sign') return openSignMode(row)
  if (action === 'lose' || action === 'restore') return changeCustomerStatus(row, action)
}
async function changeCustomerStatus(row, action) {
  const title = action === 'lose' ? '标记流失' : '恢复跟进'
  try {
    const { value } = await ElMessageBox.prompt('请填写原因，将保存到操作记录', title, { inputPattern: /\S+/, inputErrorMessage: '请填写原因' })
    await mktCustomerApi[action](row.id, { reason: value.trim() })
    ElMessage.success(action === 'lose' ? '已标记流失' : '已恢复跟进，请按需重新分派云仓')
    await load()
  } catch (error) { if (error !== 'cancel' && error !== 'close') throw error }
}

async function openCreditCode(row) {
  try {
    const { value } = await ElMessageBox.prompt(
      '请输入该企业 18 位统一社会信用代码（发起脱敏询价与正式签约前须补齐，全租户唯一防撞）',
      row.creditCode ? '更正统一社会信用代码' : '补填统一社会信用代码',
      {
        inputValue: row.creditCode || '',
        inputPlaceholder: '18 位统一社会信用代码（如 91440101...）',
        inputPattern: /^[0-9A-Za-z]{18}$/,
        inputErrorMessage: '请填写 18 位字母和数字组成的统一社会信用代码'
      }
    )
    const res = await mktCustomerApi.creditCode(row.id, { creditCode: value.trim().toUpperCase() })
    ElMessage.success('统一社会信用代码已更新')
    if (detail.visible && detail.row?.id === row.id) detail.row.creditCode = res?.creditCode || value.trim().toUpperCase()
    await load()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(error?.message || '更新失败')
  }
}

// 评级
const grade = reactive({ visible: false, row: null, value: 'D', reason: '', suggest: null })
async function openGrade(row) {
  Object.assign(grade, { visible: true, row, value: row.grade || 'D', reason: '', suggest: null })
  try { grade.suggest = await mktCustomerApi.suggestGrade(row.id) } catch (e) { /* 无建议也能评 */ }
}
const location = reactive({ visible: false, row: null, current: null, lng: null, lat: null, address: '', busy: false })
async function openLocation(row) {
  Object.assign(location, { visible: true, row, current: null, lng: null, lat: null, address: '', busy: false })
  try {
    const current = await marketingV3Api.customerLocation(row.id)
    location.current = current
    if (current.longitude != null && current.latitude != null) {
      location.lng = Number(current.longitude)
      location.lat = Number(current.latitude)
    }
  } catch (e) { ElMessage.error(e?.message || '读取客户坐标失败') }
}
async function submitLocation() {
  if (location.lng == null || location.lat == null) return ElMessage.error('请在地图上选择客户地址')
  location.busy = true
  try {
    await marketingV3Api.saveCustomerLocation(location.row.id, { longitude: location.lng, latitude: location.lat })
    ElMessage.success('客户地址坐标已登记'); location.visible = false
  } catch (e) {
    ElMessage.error(e?.message || '登记失败')
  } finally { location.busy = false }
}
async function submitGrade() {
  if (!grade.reason.trim()) return ElMessage.error('请填写依据')
  await mktCustomerApi.grade(grade.row.id, { grade: grade.value, reason: grade.reason })
  ElMessage.success('已评级'); grade.visible = false; load()
}

// 推荐人
const referrer = reactive({ visible: false, row: null, inviteCode: '', reason: '' })
function openReferrer(row) { Object.assign(referrer, { visible: true, row, inviteCode: '', reason: '' }) }
async function submitReferrer() {
  if (!referrer.inviteCode.trim()) return ElMessage.error('请输入邀请码')
  await mktCustomerApi.referrer(referrer.row.id, { inviteCode: referrer.inviteCode.trim(), reason: referrer.reason })
  ElMessage.success('已设置'); referrer.visible = false; load()
}

// 签约方式
const sign = reactive({ visible: false, row: null, value: 1 })
function openSignMode(row) { Object.assign(sign, { visible: true, row, value: 1 }) }
async function submitSign() {
  await mktCustomerApi.signMode(sign.row.id, { signMode: sign.value })
  ElMessage.success('已设置'); sign.visible = false; load()
}

// 锁定
const lock = reactive({ visible: false, row: null, data: null, newPromoterId: null })
const transferLockDialog = reactive({ visible: false, toPromoterId: null, reason: '', busy: false })
async function openLock(row) {
  lock.row = row; lock.newPromoterId = row.referrerId || null
  lock.data = await mktCustomerApi.lock(row.id)
  lock.visible = true
}
async function lockReason(fn, title) {
  const { value } = await ElMessageBox.prompt('请填写原因', title, { inputPattern: /\S+/, inputErrorMessage: '原因必填' })
  await mktCustomerApi[fn](lock.data.id, { reason: value }); ElMessage.success('已处理'); await openLock(lock.row); load()
}
function lockTransfer() {
  Object.assign(transferLockDialog, { visible: true, toPromoterId: null, reason: '', busy: false })
}
async function submitLockTransfer() {
  if (transferLockDialog.busy || !lock.data) return
  if (!transferLockDialog.toPromoterId) return ElMessage.error('请选择目标伙伴')
  const reason = transferLockDialog.reason.trim()
  if (!reason) return ElMessage.error('请填写转移原因')
  transferLockDialog.busy = true
  try {
    await mktCustomerApi.transferLock(lock.data.id, { toPromoterId: Number(transferLockDialog.toPromoterId), reason })
    transferLockDialog.visible = false
    ElMessage.success('已转移')
    await openLock(lock.row)
    load()
  } finally {
    transferLockDialog.busy = false
  }
}
async function lockPrelock() {
  if (!lock.newPromoterId) return ElMessage.error('请选择报备伙伴')
  await mktCustomerApi.prelock(lock.row.id, { promoterId: Number(lock.newPromoterId) })
  ElMessage.success('已锁定'); await openLock(lock.row); load()
}

onMounted(load)
</script>

<style scoped>
.more-action { margin-left: 10px; }
.project-note { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; margin-top: 4px; overflow-wrap: anywhere; }
.pager { margin-top: 16px; justify-content: flex-end; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.muted { color: var(--el-text-color-placeholder); }
.mb { margin-bottom: 12px; }
.lock-actions { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 16px; }
.prelock-form { display: flex; align-items: center; justify-content: center; gap: 10px; flex-wrap: wrap; width: 100%; }
.delete-target { overflow-wrap: anywhere; }
.delete-note { color: var(--el-text-color-regular); line-height: 1.7; }
.rebate-radio-group { display: flex; flex-direction: column; align-items: flex-start; gap: 8px; }
.rebate-radio-group :deep(.el-radio) { margin-right: 0; height: auto; white-space: normal; line-height: 1.5; }
.rebate-custom-input { display: flex; align-items: center; gap: 8px; margin-top: 8px; flex-wrap: wrap; }
</style>
