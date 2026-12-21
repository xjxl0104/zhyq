<template>
  <div class="page-container mkt-page">
    <div class="view-switch">
      <el-radio-group v-model="view" @change="onViewChange">
        <el-radio-button value="list">伙伴列表</el-radio-button>
        <el-radio-button value="org">组织架构</el-radio-button>
        <el-radio-button value="upgrade">达标升级管理</el-radio-button>
      </el-radio-group>
    </div>
    <OrgTree v-if="view === 'org'" />
    <!-- 达标升级管理（V3.1 第三章 P1→P2→P3→P4） -->
    <div v-if="view === 'upgrade'" class="table-card">
      <div class="toolbar" style="margin-bottom:12px">
        <el-button type="primary" :loading="upgrade.reviewing" @click="runBatchUpgradeReview">立即全量复核升级</el-button>
        <el-button :loading="upgrade.loading" @click="loadPromotionBoard">刷新进度</el-button>
        <span class="hint">V3.1 外部伙伴晋升门槛：P1→P2（在履约≥1户 或 近90天≥3万单）；P2→P3（≥3户 且 ≥15万单）；P3→P4（≥6户 且 ≥45万单，支持独立建制授牌）。升级前老合同分佣标准永久锁定不变。</span>
      </div>
      <el-table :data="upgrade.rows" v-loading="upgrade.loading" border stripe size="small">
        <el-table-column prop="promoterId" label="ID" width="65" />
        <el-table-column prop="name" label="伙伴姓名" min-width="120" />
        <el-table-column label="当前 → 目标" width="135" align="center">
          <template #default="{ row }">
            <el-tag size="small">{{ row.currentCode }}</el-tag>
            <span style="margin:0 4px">→</span>
            <el-tag size="small" type="success">{{ row.nextCode }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="在履约户数 / 门槛" width="160" align="center">
          <template #default="{ row }">
            <strong :style="{ color: row.performingClients >= row.targetClients ? '#16a34a' : '' }">{{ row.performingClients }}</strong> / {{ row.targetClients }} 户
          </template>
        </el-table-column>
        <el-table-column label="近90天有效单量 / 门槛" min-width="190" align="center">
          <template #default="{ row }">
            <strong :style="{ color: row.rolling90dOrders >= row.targetOrders90d ? '#16a34a' : '' }">{{ Number(row.rolling90dOrders || 0).toLocaleString() }}</strong> / {{ Number(row.targetOrders90d || 0).toLocaleString() }} 单
          </template>
        </el-table-column>
        <el-table-column label="达标状态" width="130" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.eligible" type="success" size="small">已达标 · 可升级</el-tag>
            <el-tag v-else-if="row.inSteadyGuard" type="info" size="small">稳岗保护期</el-tag>
            <el-tag v-else type="warning" size="small">冲刺中</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="ruleHint" label="晋升规则说明" min-width="200" show-overflow-tooltip />
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="runSingleUpgradeReview(row)">检测升级</el-button>
            <el-button v-if="row.currentCode === 'P3'" link type="success" size="small" @click="openGrantP4(row)">授牌独立P4</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 授牌独立建制 P4 弹窗 -->
    <el-dialog v-model="grantP4Dlg.visible" title="授牌独立建制 P4 招商事业部" width="500px">
      <el-alert type="info" :closable="false" style="margin-bottom:12px"
                title="P3 达标（在履约≥6户且近90天≥45万单）授牌独立 P4 后，系统物理绑定单层原孵化 P4（不跨代传递）与 100% 归口直营管家。" />
      <el-form label-width="120px" size="small">
        <el-form-item label="目标伙伴">{{ grantP4Dlg.row?.name }}（当前 {{ grantP4Dlg.row?.currentCode }}）</el-form-item>
        <el-form-item label="核定在履约户数" required>
          <el-input-number v-model="grantP4Dlg.form.performingClients" :min="0" style="width:100%" />
        </el-form-item>
        <el-form-item label="核定近90天单量" required>
          <el-input-number v-model="grantP4Dlg.form.rolling90dOrders" :min="0" :step="10000" style="width:100%" />
        </el-form-item>
        <el-form-item label="归口直营管理" required>
          <el-select v-model="grantP4Dlg.form.internalOwnerId" filterable style="width:100%" placeholder="必选：在职直营 M 或 D">
            <el-option v-for="o in directOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId" />
          </el-select>
        </el-form-item>
        <el-form-item label="原孵化 P4 ID">
          <el-input-number v-model="grantP4Dlg.form.directMentorP4Id" :min="0" style="width:100%" placeholder="可选，单层孵化奖归属" />
        </el-form-item>
        <el-form-item label="授牌说明">
          <el-input v-model="grantP4Dlg.form.charterNote" placeholder="例如：达标独立建制授牌P4招商事业部" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="grantP4Dlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="grantP4Dlg.busy" @click="submitGrantP4">确认授牌 P4</el-button>
      </template>
    </el-dialog>
    <div v-show="view === 'list'" class="search-bar">
      <el-form :inline="true" :model="query">
        <el-form-item label="姓名/手机">
          <el-input v-model="query.keyword" placeholder="姓名或手机号" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item label="角色 / 称号">
          <el-select v-model="query.positionCode" placeholder="全部" clearable style="width: 150px">
            <el-option v-for="p in externalPositions" :key="p.code" :label="`${p.code} · ${p.name}`" :value="p.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="归口直营">
          <el-select v-model="directFilter" placeholder="全部" clearable style="width: 190px" @change="onDirectFilterChange">
            <el-option label="仅看未绑定直营（P1–P4）" value="UNBOUND" />
            <el-option v-for="o in directOptions" :key="o.promoterId" :label="o.label" :value="String(o.promoterId)" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 110px">
            <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <div v-show="view === 'list'" class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openManual"><el-icon><Plus /></el-icon>新增团队成员</el-button>
        <span class="hint">双轨体系：本页专注管理外部招商伙伴（P1–P4），每位外部伙伴均须绑定归口直营（成建制 P4 仅可绑 M1–M5 或 D3–D5）；各加盟云仓的驻仓客户经理 P0 请前往「云仓管理 → 驻仓P0」维护。</span>
      </div>
      <el-table :data="list" v-loading="loading" border stripe>
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="name" label="姓名" min-width="150"><template #default="{ row }"><div>{{ row.name }}</div><div class="project-note">{{ projectLabel(row.projectId) }}</div></template></el-table-column>
        <el-table-column prop="parentId" label="上级 ID" width="85" align="center" />
        <el-table-column label="手机" width="190">
          <template #default="{ row }">{{ maskPhone(row.phone) }}<el-tag size="small" :type="row.loginable === false ? 'warning' : 'success'" style="margin-left:6px">{{ row.loginable === false ? '不可登录' : '可登录' }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="inviteCode" label="邀请码" width="105" />
        <el-table-column label="角色 / 称号" width="180">
          <template #default="{ row }">
            <el-tag v-if="row.staffTrack === 'INT_M' || row.staffTrack === 'INT_D'" :type="row.staffTrack === 'INT_M' ? 'primary' : 'success'">
              {{ row.directGrade }} · {{ row.staffTrack === 'INT_M' ? '直营经理' : '直营业务' }}
            </el-tag>
            <el-tag v-else :type="row.positionCode === 'P0' ? 'warning' : ''">{{ row.positionCode }} · {{ positionName(row.positionCode) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="归口直营管理" min-width="180">
          <template #default="{ row }">
            <template v-if="isExternalP(row.positionCode)">
              <div v-if="row.internalOwnerId" class="owner-cell">
                <el-tag size="small" :type="row.internalOwnerTrack === 'INT_M' ? 'primary' : 'success'">
                  {{ row.internalOwnerGrade || '直营' }} · {{ row.internalOwnerName || ('#' + row.internalOwnerId) }}
                </el-tag>
              </div>
              <div v-else class="owner-cell">
                <el-tag size="small" type="danger">未绑定直营</el-tag>
                <el-button link type="primary" size="small" @click="openDirectOwner(row)">立即绑定</el-button>
              </div>
            </template>
            <span v-else-if="row.staffTrack === 'INT_M' || row.staffTrack === 'INT_D'" class="hint">直营体系成员</span>
            <span v-else class="hint">—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="85">
          <template #default="{ row }"><el-tag :type="statusType(row.status)">{{ statusText(row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="source" label="来源" width="75" />
        <el-table-column prop="createTime" label="注册时间" width="155" />
        <el-table-column label="操作" :width="canDelete ? 250 : 200" :fixed="isMobile ? false : 'right'">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button v-if="row.status === 1" link type="primary" @click="freeze(row)">冻结</el-button>
            <el-button v-else-if="row.status === 2" link type="primary" @click="unfreeze(row)">解冻</el-button>
            <el-button v-else-if="row.status === 3" link type="primary" @click="audit(row, true)">审核通过</el-button>
            <el-dropdown trigger="click" @command="handleMore($event, row)">
              <el-button link type="primary" class="more-action">更多</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="isExternalP(row.positionCode)" command="directOwner">绑定/更换直营管理</el-dropdown-item>
                  <el-dropdown-item v-if="canReviewAccount" command="account">收款资料</el-dropdown-item>
                  <el-dropdown-item command="position">调岗</el-dropdown-item>
                  <el-dropdown-item command="parent">改上级</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-button v-if="canDelete" link type="danger" :disabled="removal.busy" @click="openDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination class="pager" background layout="total, prev, pager, next, sizes"
                     :total="total" v-model:current-page="query.pageNo"
                     v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" @change="load" />
    </div>

    <el-dialog v-model="removal.visible" title="删除伙伴" width="min(92vw, 480px)"
               :close-on-click-modal="false" :close-on-press-escape="!removal.busy" :show-close="!removal.busy">
      <p class="delete-target">确认删除伙伴「{{ removal.row?.name || '未填写姓名' }}」<span v-if="removal.row?.phone">（{{ maskPhone(removal.row.phone) }}）</span>？</p>
      <p class="delete-note">删除后该伙伴将从列表移除，原账号退出登录，操作记录保留。已清空的推荐客户不影响删除；仍有下级、有效客户或合同、订单、资金记录时不可删除，可使用冻结功能。</p>
      <el-form label-position="top" @submit.prevent="submitDelete">
        <el-form-item label="删除原因" required>
          <el-input v-model="removal.reason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :disabled="removal.busy" placeholder="例如：重复录入、测试账号清理" aria-label="删除原因" />
        </el-form-item>
      </el-form>
      <el-alert v-if="removal.error" :title="removal.error" type="error" :closable="false" show-icon />
      <template #footer>
        <el-button :disabled="removal.busy" @click="removal.visible = false">取消</el-button>
        <el-button type="danger" :loading="removal.busy" :disabled="!removal.reason.trim()" @click="submitDelete">确认删除</el-button>
      </template>
    </el-dialog>

    <!-- 录入伙伴 -->
    <el-dialog v-model="manual.visible" title="新增团队成员" width="520px">
      <el-form ref="manualRef" :model="manual.form" :rules="manualRules" label-width="100px">
        <el-form-item label="成员类型">
          <el-radio-group v-model="manual.form.memberType">
            <el-radio value="login">登录成员</el-radio>
            <el-radio value="nologin">不登录成员</el-radio>
          </el-radio-group>
          <div class="hint">{{ manual.form.memberType === 'login' ? '必须填写手机号；该手机号微信授权登录小程序后自动绑定本档案。' : '不填手机号，只作记录和绩效核算对象，不能登录小程序。' }}</div>
        </el-form-item>
        <el-form-item label="姓名" prop="name"><el-input v-model="manual.form.name" /></el-form-item>
        <el-form-item v-if="manual.form.memberType === 'login'" label="手机号" prop="phone"><el-input v-model="manual.form.phone" maxlength="11" /></el-form-item>
        <el-form-item label="上级邀请码">
          <el-input v-model="manual.form.parentInviteCode" placeholder="留空 = 独立根节点" maxlength="8" />
        </el-form-item>
        <el-form-item label="岗位">
          <el-select v-model="manual.form.positionCode" style="width: 100%">
            <el-option v-for="p in externalPositions" :key="p.code" :label="`${p.code} · ${p.name}`" :value="p.code" />
          </el-select>
          <div class="hint">注：驻仓客户经理 P0 归属加盟云仓管理，请在「云仓管理 → 驻仓P0」中维护。</div>
        </el-form-item>
        <el-form-item v-if="isExternalP(manual.form.positionCode)" label="归口直营管理" prop="internalOwnerId" required>
          <el-select v-model="manual.form.internalOwnerId" filterable style="width: 100%" placeholder="必选：直营经理 M 或直营业务 D">
            <el-option v-for="o in directOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId"
                       :disabled="manual.form.positionCode === 'P4' && !canOwnP4(o)" />
          </el-select>
          <div v-if="manual.form.positionCode === 'P4'" class="hint">按 V3.1 规范，成建制 P4 仅可绑定直营经理（M1–M5）或资深直营业务（D3–D5）。</div>
          <div class="hint" v-if="!directOptions.length">暂无在职直营人员，请先切换到顶部「直营管理」新增直营经理 M 或直营业务 D。</div>
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="manual.form.remark" type="textarea" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="manual.visible = false">取消</el-button>
        <el-button type="primary" @click="submitManual">保存</el-button>
      </template>
    </el-dialog>

    <!-- 调岗 / 改上级 / 冻结 / 绑定直营:统一的带原因弹窗 -->
    <el-dialog v-model="act.visible" :title="act.title" width="460px">
      <el-form label-width="100px">
        <el-form-item v-if="act.type === 'position'" label="新岗位">
          <el-select v-model="act.value" style="width: 100%">
            <el-option v-for="p in externalPositions" :key="p.code" :label="`${p.code} · ${p.name}`" :value="p.code" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="act.type === 'parent'" label="新上级伙伴">
          <PromoterSelect v-model="act.value" :exclude-id="act.row?.id" clearable placeholder="搜索姓名、手机号或邀请码（留空设为根节点）" />
        </el-form-item>
        <el-form-item v-if="act.type === 'directOwner'" label="归口直营管理" required>
          <el-select v-model="act.value" filterable style="width: 100%" placeholder="选择在职直营经理 M 或直营业务 D">
            <el-option v-for="o in directOptions" :key="o.promoterId" :label="o.label" :value="o.promoterId"
                       :disabled="act.row?.positionCode === 'P4' && !canOwnP4(o)" />
          </el-select>
          <div v-if="act.row?.positionCode === 'P4'" class="hint">按 V3.1 规范，成建制 P4 仅可绑定直营经理（M1–M5）或资深直营业务（D3–D5）。</div>
        </el-form-item>
        <el-form-item label="原因" required>
          <el-input v-model="act.reason" type="textarea" placeholder="必填,写入审计" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="act.visible = false">取消</el-button>
        <el-button type="primary" @click="submitAct">确定</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="accountReview.visible" title="收款资料人工审核" width="560px">
      <el-alert title="请按园区流程核对资料后审核。此操作不代表第三方实名认证。" type="info" :closable="false" />
      <el-descriptions v-if="accountReview.data?.submitted" :column="1" border style="margin-top:16px">
        <el-descriptions-item label="姓名">{{ accountReview.data.realName }}</el-descriptions-item>
        <el-descriptions-item label="身份证号">{{ accountReview.data.idNo }}</el-descriptions-item>
        <el-descriptions-item label="收款方式">{{ ['微信','银行卡','支付宝'][accountReview.data.accountType - 1] }}</el-descriptions-item>
        <el-descriptions-item label="收款账号">{{ accountReview.data.accountNo }}</el-descriptions-item>
        <el-descriptions-item label="开户行">{{ accountReview.data.bankName || '—' }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ {0:'待审核',1:'已通过',2:'已退回'}[accountReview.data.reviewStatus] }}</el-descriptions-item>
        <el-descriptions-item label="审核说明">{{ accountReview.data.reviewReason || '—' }}</el-descriptions-item>
      </el-descriptions>
      <el-empty v-else description="伙伴尚未提交收款资料" />
      <el-input v-if="accountReview.data?.reviewStatus === 0" v-model="accountReview.reason" type="textarea" maxlength="500" placeholder="填写核对依据或退回原因" style="margin-top:16px" />
      <template #footer>
        <el-button @click="accountReview.visible = false">关闭</el-button>
        <template v-if="accountReview.data?.reviewStatus === 0">
          <el-button :disabled="accountReview.busy" @click="reviewAccount(false)">退回补充</el-button>
          <el-button type="primary" :loading="accountReview.busy" @click="reviewAccount(true)">审核通过</el-button>
        </template>
      </template>
    </el-dialog>
    <!-- 详情 Drawer -->
    <el-drawer v-model="detail.visible" :title="`伙伴详情 · ${detail.row?.name || ''}`" size="720px">
      <el-tabs v-model="detail.tab" @tab-change="loadTab">
        <el-tab-pane label="资料" name="info">
          <el-descriptions :column="2" border v-if="detail.row">
            <el-descriptions-item label="姓名">{{ detail.row.name }}</el-descriptions-item>
            <el-descriptions-item label="手机">{{ maskPhone(detail.row.phone) }}</el-descriptions-item>
            <el-descriptions-item label="邀请码">{{ detail.row.inviteCode }}</el-descriptions-item>
            <el-descriptions-item label="角色 / 称号">{{ detail.row.positionCode }} · {{ positionName(detail.row.positionCode) }}</el-descriptions-item>
            <el-descriptions-item label="定价权限" :span="2">{{ detail.row.positionCode === 'P0' ? '驻仓客户经理，固定享池一 15% + 池二 5% 护价奖' : detail.row.positionCode === 'P4' ? '可在小程序内微调所属外部团队池（70% / 65%）分配比例' : '由所属 P4 配置团队池分配，升级前老合同标准不变' }}</el-descriptions-item>
            <el-descriptions-item v-if="isExternalP(detail.row.positionCode)" label="归口直营管理" :span="2">
              <span v-if="detail.row.internalOwnerId">{{ detail.row.internalOwnerGrade || '直营' }} · {{ detail.row.internalOwnerName || ('#' + detail.row.internalOwnerId) }}</span>
              <el-tag v-else size="small" type="danger">尚未绑定直营管理</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="上级 ID">{{ detail.row.parentId || '—(根节点)' }}</el-descriptions-item>
            <el-descriptions-item label="路径">{{ detail.row.path }}</el-descriptions-item>
            <el-descriptions-item label="状态">{{ statusText(detail.row.status) }}</el-descriptions-item>
            <el-descriptions-item label="岗位起始">{{ detail.row.positionSince || '-' }}</el-descriptions-item>
            <el-descriptions-item label="备注" :span="2">{{ detail.row.remark || '-' }}</el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>
        <el-tab-pane label="团队(直属)" name="team">
          <el-table :data="detail.team" size="small" border>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="姓名" />
            <el-table-column label="岗位"><template #default="{ row }">{{ positionName(row.positionCode) }}</template></el-table-column>
            <el-table-column label="状态"><template #default="{ row }">{{ statusText(row.status) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="绩效" name="commissions">
          <el-table :data="detail.commissions" size="small" border>
            <el-table-column prop="referralOrderId" label="订单" width="80" />
            <el-table-column prop="positionCode" label="岗位" width="70" />
            <el-table-column label="计佣依据" min-width="180"><template #default="{ row }"><CommissionBasis :row="row" /></template></el-table-column>
            <el-table-column label="金额(元)" width="110" align="right"><template #default="{ row }">{{ row.pricingId != null ? Number(row.amount || 0).toFixed(3) : money(row.amount) }}</template></el-table-column>
            <el-table-column label="状态"><template #default="{ row }">{{ commissionStatus(row.status) }}</template></el-table-column>
            <el-table-column prop="createTime" label="时间" width="160" />
          </el-table>
          <el-pagination class="pager" small background layout="total, prev, pager, next" :total="detail.commissionTotal"
                         v-model:current-page="detail.commissionPage" :page-size="20" @current-change="loadCommissions" />
        </el-tab-pane>
        <el-tab-pane label="岗位史" name="history">
          <el-table :data="detail.history" size="small" border>
            <el-table-column prop="fromCode" label="从" width="70" />
            <el-table-column prop="toCode" label="到" width="70" />
            <el-table-column prop="reason" label="方式" width="80" />
            <el-table-column prop="operator" label="操作人" width="100" />
            <el-table-column prop="note" label="说明" />
            <el-table-column prop="createTime" label="时间" width="160" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { mktPromoterApi, mktPositionApi, mktDirectStaffApi } from '@/api/marketing'
import { money } from '@/utils/format'
import { hasPermission } from '@/utils/permission'
import { useProjectStore } from '@/stores/project'
import { useResponsive } from '@/composables/useResponsive'
import CommissionBasis from './CommissionBasis.vue'
import OrgTree from './OrgTree.vue'
import PromoterSelect from './PromoterSelect.vue'

// list = 伙伴列表；org = 组织架构；upgrade = 达标升级管理
const view = ref('list')
const upgrade = reactive({ loading: false, reviewing: false, rows: [] })
const grantP4Dlg = reactive({
  visible: false, busy: false, row: null,
  form: { performingClients: 6, rolling90dOrders: 450000, internalOwnerId: null, directMentorP4Id: null, charterNote: '达标独立建制授牌P4招商事业部' }
})
function onViewChange(val) {
  if (val === 'upgrade') loadPromotionBoard()
}
async function loadPromotionBoard() {
  upgrade.loading = true
  try {
    upgrade.rows = (await mktPromoterApi.promotionBoard()) || []
  } catch (e) {
    ElMessage.error(e?.message || '达标升级看板加载失败')
  } finally {
    upgrade.loading = false
  }
}
async function runBatchUpgradeReview() {
  upgrade.reviewing = true
  try {
    const changed = await mktPositionApi.reviewNow()
    ElMessage.success(`全量复核完成，本次达标自动升级 ${changed || 0} 人`)
    await loadPromotionBoard()
    await load()
  } finally {
    upgrade.reviewing = false
  }
}
async function runSingleUpgradeReview(row) {
  const res = await mktPromoterApi.reviewPromote(row.promoterId)
  if (res?.promoted) ElMessage.success(res.message || '升级成功')
  else ElMessage.info(res?.message || '暂未达标')
  await loadPromotionBoard()
  await load()
}
async function openGrantP4(row) {
  await loadDirectOptions()
  grantP4Dlg.row = row
  grantP4Dlg.form = {
    performingClients: row.performingClients || 0,
    rolling90dOrders: row.rolling90dOrders || 0,
    internalOwnerId: row.internalOwnerId || null,
    directMentorP4Id: row.nearestMentorP4Id || null,
    charterNote: '达标独立建制授牌P4招商事业部'
  }
  grantP4Dlg.visible = true
}
async function submitGrantP4() {
  if (!grantP4Dlg.form.internalOwnerId) return ElMessage.warning('请选择归口直营管理人员')
  grantP4Dlg.busy = true
  try {
    await mktPromoterApi.grantP4(grantP4Dlg.row.promoterId, grantP4Dlg.form)
    ElMessage.success(`已授牌 ${grantP4Dlg.row.name} 为独立建制 P4 招商事业部`)
    grantP4Dlg.visible = false
    await loadPromotionBoard()
    await load()
  } finally {
    grantP4Dlg.busy = false
  }
}
const directOptions = ref([])
const directFilter = ref('')
const DEFAULT_ROLE_TITLES = {
  P4: '招商事业部总监',
  P3: '资深招商经理',
  P2: '高级招商主管',
  P1: '招商专员',
  P0: '驻仓客户经理'
}
const isExternalP = (code) => ['P1', 'P2', 'P3', 'P4'].includes(code)
const projectStore = useProjectStore()
const { isMobile } = useResponsive()
const projectLabel = id => id == null ? '待分配园区' : (projectStore.projects.find(p => String(p.id) === String(id))?.name || `园区 #${id}`)

const statusOptions = [
  { value: 1, label: '正常' }, { value: 2, label: '冻结' }, { value: 3, label: '待审核' }, { value: 4, label: '已退出' }
]
const statusText = (v) => statusOptions.find(s => s.value === v)?.label || '-'
const statusType = (v) => ({ 1: 'success', 2: 'warning', 3: 'warning', 4: 'info' }[v] || 'info')
const commissionStatus = (v) => ({ 1: '冻结', 2: '可结算', 3: '已结算', 4: '已支取', 5: '作废' }[v] || '-')
const maskPhone = (p) => (p && p.length === 11 ? p.slice(0, 3) + '****' + p.slice(7) : p || '未录入')

const canReviewAccount = computed(() => hasPermission('crm:marketing:account:audit'))
const canDelete = computed(() => hasPermission('ROLE_admin'))
const removal = reactive({ visible: false, row: null, reason: '', busy: false, error: '' })
function openDelete(row) {
  if (!hasPermission('ROLE_admin') || removal.busy) return
  Object.assign(removal, { visible: true, row: { id: row.id, name: row.name, phone: row.phone }, reason: '', error: '' })
}
async function submitDelete() {
  if (!hasPermission('ROLE_admin') || !removal.visible || !removal.row || removal.busy) return
  const reason = removal.reason.trim()
  if (!reason) { removal.error = '请填写删除原因'; return }
  if (reason.length > 500) { removal.error = '删除原因不能超过 500 字'; return }
  const id = removal.row.id
  removal.busy = true
  removal.error = ''
  try {
    await mktPromoterApi.remove(id, { reason })
    removal.visible = false
    if (detail.row?.id === id) detail.visible = false
    if (accountReview.id === id) accountReview.visible = false
    if (list.value.length === 1 && query.pageNo > 1) query.pageNo -= 1
    ElMessage.success('伙伴已删除')
    await load()
  } catch (error) {
    if (removal.visible) removal.error = error?.message || '删除失败，请稍后重试'
  } finally { removal.busy = false }
}
const accountReview = reactive({ visible:false, id:null, data:null, reason:'', busy:false })
async function openAccount(row) {
  const data = await mktPromoterApi.account(row.id)
  Object.assign(accountReview, { visible:true, id:row.id, data, reason:'', busy:false })
}
async function reviewAccount(pass) {
  if (!accountReview.reason.trim()) return ElMessage.error('请填写审核依据或退回原因')
  accountReview.busy = true
  try {
    await mktPromoterApi.reviewAccount(accountReview.id, { version:accountReview.data.version, pass, reason:accountReview.reason })
    ElMessage.success('审核结果已保存'); accountReview.visible = false; await load()
  } finally { accountReview.busy = false }
}
const positions = ref([])
const externalPositions = computed(() => (positions.value || []).filter(x => x.code !== 'P0'))
const positionName = (code) => positions.value.find(p => p.code === code)?.name || DEFAULT_ROLE_TITLES[code] || code

const loading = ref(false)
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, keyword: '', positionCode: null, status: null, internalOwnerId: null, unboundOnly: null })

async function loadDirectOptions() {
  try {
    if (typeof mktDirectStaffApi?.options !== 'function') return
    directOptions.value = (await mktDirectStaffApi.options()) || []
  } catch {
    directOptions.value = []
  }
}
function onDirectFilterChange(val) {
  if (val === 'UNBOUND') {
    query.internalOwnerId = null
    query.unboundOnly = true
  } else if (val) {
    query.internalOwnerId = Number(val)
    query.unboundOnly = null
  } else {
    query.internalOwnerId = null
    query.unboundOnly = null
  }
  search()
}
function onDirectChanged() {
  loadDirectOptions()
  load()
}

async function load() {
  loading.value = true
  try {
    const res = await mktPromoterApi.page(query)
    list.value = res.records
    total.value = res.total
  } finally { loading.value = false }
}
function search() { query.pageNo = 1; load() }
function reset() {
  directFilter.value = ''
  Object.assign(query, { pageNo: 1, keyword: '', positionCode: null, status: null, internalOwnerId: null, unboundOnly: null })
  load()
}

// ---- 录入 ----
const manualRef = ref()
const manual = reactive({ visible: false, form: emptyManual() })
function emptyManual() { return { memberType: 'login', name: '', phone: '', parentInviteCode: '', positionCode: 'P1', internalOwnerId: null, remark: '' } }
const manualRules = {
  name: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  phone: [{ required: true, pattern: /^1\d{10}$/, message: '请输入 11 位手机号', trigger: 'blur' }],
  internalOwnerId: [{
    validator: (_rule, val, cb) => {
      if (isExternalP(manual.form.positionCode) && !val) cb(new Error('P1–P4 伙伴必须选择归口直营管理'))
      else cb()
    },
    trigger: 'change'
  }]
}
async function openManual() {
  await loadDirectOptions()
  Object.assign(manual.form, emptyManual())
  manual.visible = true
}
async function submitManual() {
  await manualRef.value.validate()
  const { memberType, ...payload } = manual.form
  if (memberType !== 'login') payload.phone = ''
  if (!isExternalP(payload.positionCode)) delete payload.internalOwnerId
  await mktPromoterApi.manual(payload)
  ElMessage.success('已新增')
  manual.visible = false
  load()
}

// ---- 调岗 / 改上级 / 冻结 / 绑定直营 ----
const act = reactive({ visible: false, type: '', title: '', row: null, value: null, reason: '' })
function openPosition(row) { Object.assign(act, { visible: true, type: 'position', title: '手动调岗', row, value: row.positionCode, reason: '' }) }
function openParent(row) { Object.assign(act, { visible: true, type: 'parent', title: '改上级(终身绑定,仅运营可改)', row, value: row.parentId, reason: '' }) }
const P4_ALLOWED_GRADES = new Set(['M1', 'M2', 'M3', 'M4', 'M5', 'D3', 'D4', 'D5'])
const canOwnP4 = (opt) => P4_ALLOWED_GRADES.has(String(opt?.directGrade || '').toUpperCase())
async function openDirectOwner(row) {
  await loadDirectOptions()
  Object.assign(act, { visible: true, type: 'directOwner', title: '绑定 / 更换归口直营管理', row, value: row.internalOwnerId || null, reason: '后台指定直营归口' })
}
function freeze(row) { Object.assign(act, { visible: true, type: 'freeze', title: '冻结伙伴', row, value: null, reason: '' }) }
async function submitAct() {
  if (!act.reason.trim()) return ElMessage.error('请填写原因')
  const id = act.row.id
  if (act.type === 'position') await mktPromoterApi.position(id, { code: act.value, reason: act.reason })
  else if (act.type === 'parent') await mktPromoterApi.parent(id, { parentId: act.value, reason: act.reason })
  else if (act.type === 'directOwner') {
    if (!act.value) return ElMessage.error('请选择归口直营管理人员')
    await mktPromoterApi.bindDirectOwner(id, { directOwnerId: act.value, reason: act.reason })
  }
  else if (act.type === 'freeze') await mktPromoterApi.freeze(id, { reason: act.reason })
  ElMessage.success('已处理')
  act.visible = false
  load()
}
async function unfreeze(row) { await mktPromoterApi.unfreeze(row.id); ElMessage.success('已解冻'); load() }
async function audit(row, pass) { await mktPromoterApi.audit(row.id, { pass, reason: pass ? '后台审核通过' : '' }); ElMessage.success('已审核'); load() }

// ---- 详情 ----
const detail = reactive({ visible: false, tab: 'info', row: null, team: [], commissions: [], commissionTotal: 0, commissionPage: 1, history: [] })
const MORE_ACTIONS = {
  directOwner: (row) => openDirectOwner(row),
  account: (row) => openAccount(row),
  position: (row) => openPosition(row),
  parent: (row) => openParent(row)
}
function handleMore(command, row) { MORE_ACTIONS[command]?.(row) }

async function openDetail(row) {
  detail.row = await mktPromoterApi.get(row.id)
  detail.tab = 'info'
  detail.team = []; detail.commissions = []; detail.commissionTotal = 0; detail.commissionPage = 1; detail.history = []
  detail.visible = true
}
async function loadTab(name) {
  const id = detail.row.id
  if (name === 'team' && !detail.team.length) detail.team = await mktPromoterApi.team(id)
  if (name === 'commissions' && !detail.commissions.length) await loadCommissions()
  if (name === 'history' && !detail.history.length) detail.history = await mktPromoterApi.history(id)
}
async function loadCommissions() {
  const res = await mktPromoterApi.commissions(detail.row.id, { pageNo: detail.commissionPage, pageSize: 20 })
  detail.commissions = res.records; detail.commissionTotal = res.total
}

onMounted(() => {
  mktPositionApi.list().then((res) => { positions.value = res || [] }).catch(() => { positions.value = [] })
  loadDirectOptions()
  load()
})
</script>

<style scoped>
.owner-cell { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.delete-target { margin: 0 0 12px; overflow-wrap: anywhere; color: var(--el-text-color-primary); }
.delete-note { margin: 0 0 20px; line-height: 1.7; color: var(--el-text-color-regular); }
.project-note { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; margin-top: 4px; overflow-wrap: anywhere; }
.toolbar { display: flex; align-items: center; gap: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.pager { margin-top: 16px; justify-content: flex-end; }
.view-switch { margin-bottom: 12px; }
</style>
