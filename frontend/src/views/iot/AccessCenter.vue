<template>
  <div class="page-container access-center">
    <!-- 顶部标题与状态 -->
    <div class="page-header">
      <div>
        <h3 class="page-title">智慧物联 · 门禁梯控中心</h3>
        <div class="header-sub">
          <el-tag :type="overview.configured ? 'success' : 'warning'" size="small" effect="plain">
            {{ overview.configured ? `已接入海康平台：${overview.apiUrl}` : '待配置海康 OpenAPI 凭据' }}
          </el-tag>
        </div>
      </div>
      <div class="header-actions">
        <el-button type="warning" plain :disabled="!overview.configured" @click="openDiagnoseDialog()">
          人员/电梯诊断
        </el-button>
        <el-button :loading="probingCapabilities" :disabled="!overview.configured" @click="runCapabilityProbe()">
          检测海康接口权限
        </el-button>
        <el-button :loading="syncing" :disabled="!overview.configured" @click="syncToLedger()">同步门禁台账</el-button>
        <el-button type="primary" plain :loading="loadingOverview" @click="reloadAll()">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="loaded && !overview.configured"
      title="尚未配置海康 iSecure Center OpenAPI 凭据"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 4px"
    >
      请先在「智能安防」右上角完成海康平台「接入配置」，保存后本页自动拉取门禁、梯控与人员数据。
    </el-alert>

    <!-- 紧急一键批量恢复自动失效人员提示条 -->
    <div v-if="grantStats.autoExpired > 0" class="emergency-restore-bar">
      <div class="emergency-restore-bar__text">
        检测到 <strong>{{ grantStats.autoExpired }}</strong> 名员工当前处于「未打卡自动失效」停权状态，可一键全部恢复并重新下发至门禁与梯控设备。
      </div>
      <div class="emergency-restore-bar__actions">
        <el-button type="danger" :loading="batchRestoringExpired" @click="handleRestoreAllAutoExpired()">
          一键全部恢复 ({{ grantStats.autoExpired }} 人) 并下发设备
        </el-button>
        <el-button plain @click="jumpToAutoExpiredList()">查看失效名单</el-button>
      </div>
    </div>

    <!-- OpenAPI 能力探测结果条 -->
    <div v-if="capabilityPanel.visible" class="capability-bar">
      <div class="capability-bar__head">
        <span class="capability-bar__title">海康 OpenAPI 接口连通与权限检测</span>
        <el-button link size="small" @click="capabilityPanel.visible = false">收起</el-button>
      </div>
      <div class="capability-pills">
        <el-tooltip
          v-for="item in capabilityPanel.checks"
          :key="item.api"
          :content="`${item.api}：${item.message}`"
          placement="top"
        >
          <el-tag :type="item.ok ? 'success' : 'warning'" effect="light" size="small">
            {{ item.label }} · {{ item.ok ? '已开通' : '需核查' }}
          </el-tag>
        </el-tooltip>
      </div>
    </div>

    <!-- 统计卡片 -->
    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-label">门禁组织模板</div>
        <div class="stat-value is-primary">{{ managedOrgs.length }}</div>
        <div class="stat-sub">已配租户自助账号 {{ tenantAccounts.length }} 个</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">在权 / 未打卡失效</div>
        <div class="stat-value is-success">
          {{ grantStats.active }}
          <span v-if="grantStats.autoExpired > 0" class="stat-inline-danger">/ {{ grantStats.autoExpired }} 失效</span>
        </div>
        <div class="stat-sub">已冻结 {{ grantStats.frozen }} · 待确认申报 {{ pendingEnrollCount }} 条</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">门禁 / 梯控读卡点</div>
        <div class="stat-value">{{ overview.doorTotal }}</div>
        <div class="stat-sub">在线 {{ overview.onlineCount }} · 离线 {{ overview.offlineCount }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">梯控主机（DS-K2210）</div>
        <div class="stat-value">{{ overview.elevatorTotal }}</div>
        <div class="stat-sub">受控楼层通道 {{ overview.floorTotal }} 个 · 人员库 {{ overview.personTotal }}</div>
      </div>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <!-- Tab 1: 海康组织树与按组织录人 -->
      <el-tab-pane label="海康组织与按组织录人" name="orgs">
        <div class="filter-bar">
          <el-button type="primary" :loading="importingOrgs" :disabled="!overview.configured" @click="handleImportHikOrgs(false)">
            同步海康组织树
          </el-button>
          <el-button
            type="warning"
            plain
            :loading="importingOrgs"
            :disabled="!overview.configured"
            @click="handleImportHikOrgs(true)"
          >
            按海康子组织校准楼层模板
          </el-button>
          <el-button plain @click="openOrgDialog(null, selectedOrg)">+ 新建海康子组织</el-button>
          <el-checkbox v-model="onlyNonEmptyOrgs" style="margin-left: 4px">仅看有人员组织</el-checkbox>
          <div class="filter-spacer" />
          <el-input
            v-model="orgKeyword"
            placeholder="搜索海康组织 / 楼层 / 企业"
            clearable
            style="width: 240px"
            @keyup.enter="loadManagedOrgs()"
            @clear="loadManagedOrgs()"
          />
          <el-button type="primary" plain :loading="loadingManagedOrgs" @click="loadManagedOrgs()">查询</el-button>
        </div>

        <div v-loading="loadingManagedOrgs" class="org-tree-workspace">
          <!-- 左侧：严格 1:1 对应海康组织架构树 -->
          <div class="org-tree-pane">
            <div class="org-tree-pane__head">
              <span>海康组织体系（{{ filteredManagedOrgs.length }}）</span>
            </div>
            <div v-if="!orgTreeData.length" class="empty-tip" style="padding: 28px 12px">
              {{ managedOrgs.length ? '当前筛选下无匹配组织' : '请点击上方「同步海康组织树」' }}
            </div>
            <el-tree
              v-else
              ref="orgTreeRef"
              :data="orgTreeData"
              node-key="id"
              :props="{ label: 'orgName', children: 'children' }"
              highlight-current
              :expand-on-click-node="false"
              :default-expanded-keys="defaultExpandedOrgIds"
              :current-node-key="selectedOrgId"
              @node-click="onSelectOrgNode"
            >
              <template #default="{ data }">
                <div class="tree-node-row">
                  <span class="tree-node-name" :title="data.orgPathName || data.orgName">{{ data.orgName }}</span>
                  <span class="tree-node-meta">
                    <span v-if="extractOrgFloorShort(data)" class="tree-floor-chip">{{ extractOrgFloorShort(data) }}</span>
                    <span class="tree-count-chip" :class="{ 'is-zero': !data.memberTotal }">{{ data.memberTotal }}</span>
                  </span>
                </div>
              </template>
            </el-tree>
          </div>

          <!-- 右侧：当前选中海康组织的权限模板、下级子组织与成员明细 -->
          <div class="org-detail-pane">
            <template v-if="selectedOrg">
              <div class="org-detail-head">
                <div>
                  <div class="org-detail-title-row">
                    <span class="org-detail-name">{{ selectedOrg.orgName }}</span>
                    <el-tag v-if="selectedOrg.defaultWorkerType === 'TEMP'" type="warning" size="small" effect="plain">默认临时工</el-tag>
                    <el-tag v-if="selectedOrg.tenantName" type="primary" size="small" effect="light">{{ selectedOrg.tenantName }}</el-tag>
                    <el-tag size="small" type="success" effect="plain">在权 {{ selectedOrg.activeCount }}</el-tag>
                    <el-tag v-if="selectedOrg.autoExpiredCount > 0" size="small" type="danger" effect="plain">失效 {{ selectedOrg.autoExpiredCount }}</el-tag>
                    <el-tag v-if="selectedOrg.frozenCount > 0" size="small" type="warning" effect="plain">冻结 {{ selectedOrg.frozenCount }}</el-tag>
                  </div>
                  <div class="org-detail-path">{{ selectedOrg.orgPathName || selectedOrg.orgName }}</div>
                </div>
                <div class="org-detail-actions">
                  <el-button type="primary" size="small" :disabled="!overview.configured" @click="openOrgEnrollDialog(selectedOrg)">
                    + 在本组织录人
                  </el-button>
                  <el-button size="small" plain @click="openOrgDialog(selectedOrg)">配置本组织权限</el-button>
                  <el-button size="small" type="success" plain @click="handleSyncOrgMembers(selectedOrg)">
                    同步模板给成员
                  </el-button>
                  <el-dropdown trigger="click" @command="(cmd) => onOrgMenuCmd(selectedOrg, cmd)">
                    <el-button size="small" plain>更多</el-button>
                    <template #dropdown>
                      <el-dropdown-menu>
                        <el-dropdown-item command="addChild">+ 在此下新建子组织</el-dropdown-item>
                        <el-dropdown-item command="account">开通租户自助账号</el-dropdown-item>
                        <el-dropdown-item divided command="delete">删除此组织</el-dropdown-item>
                      </el-dropdown-menu>
                    </template>
                  </el-dropdown>
                </div>
              </div>

              <!-- 本组织默认权限摘要条 -->
              <div class="org-perm-strip">
                <div class="org-perm-strip__item">
                  <span class="org-perm-label">默认门禁：</span>
                  <div v-if="selectedOrgDoorPills.length" class="pill-group">
                    <span
                      v-for="pill in selectedOrgDoorPills.slice(0, 6)"
                      :key="pill.key"
                      class="access-pill"
                      :class="pill.variant === 'office' ? 'pill-office' : 'pill-door'"
                    >
                      <span class="pill-dot" />
                      <span class="pill-label">{{ pill.label }}</span>
                    </span>
                    <span v-if="selectedOrgDoorPills.length > 6" class="access-pill pill-more">+{{ selectedOrgDoorPills.length - 6 }}</span>
                  </div>
                  <span v-else class="access-pill pill-empty">未配置</span>
                </div>
                <div class="org-perm-strip__item">
                  <span class="org-perm-label">默认梯控：</span>
                  <div v-if="selectedOrgElev.floorGroups.length" class="pill-group">
                    <span v-for="fg in selectedOrgElev.floorGroups" :key="fg.label" class="access-pill pill-floor">{{ fg.label }}</span>
                    <span v-if="selectedOrgElev.elevatorLabel" class="access-pill pill-elevator">{{ selectedOrgElev.elevatorLabel }}</span>
                  </div>
                  <span v-else class="access-pill pill-empty">未配置</span>
                </div>
                <div class="org-perm-strip__item">
                  <span class="org-perm-label">默认策略：</span>
                  <span class="org-perm-val">
                    {{ selectedOrg.followContractEnd && selectedOrg.tenantRefId ? '跟随企业合同到期' : `有效 ${selectedOrg.defaultValidDays} 天` }}
                    ·
                    {{ selectedOrg.inactivityDaysOverride === 0 ? '未打卡免检' : (selectedOrg.inactivityDaysOverride > 0 ? `连续${selectedOrg.inactivityDaysOverride}天未打卡失效` : `跟随全局(${inactivityRule.inactiveDays}天)`) }}
                  </span>
                </div>
              </div>

              <!-- 下级子组织快捷卡片（如云山快仓下的各楼层组织） -->
              <div v-if="selectedOrgChildren.length" class="sub-org-section">
                <div class="sub-org-section__title">下级子组织（{{ selectedOrgChildren.length }}）</div>
                <div class="sub-org-chips">
                  <div
                    v-for="ch in selectedOrgChildren"
                    :key="ch.id"
                    class="sub-org-card"
                    @click="selectOrgById(ch.id)"
                  >
                    <div class="sub-org-card__top">
                      <span class="sub-org-card__name">{{ ch.orgName }}</span>
                      <el-tag size="small" type="success" effect="plain">{{ ch.activeCount }} / {{ ch.memberTotal }} 人</el-tag>
                    </div>
                    <div class="sub-org-card__floors">
                      <span>{{ ch.floorNames || '未配置楼层' }}</span>
                    </div>
                  </div>
                </div>
              </div>

              <!-- 当前选中组织成员实时台账 -->
              <div class="org-members-section">
                <div class="org-members-bar">
                  <span class="org-members-title">
                    组织成员（{{ orgMemberList.length }} 人{{ selectedOrg.childCount > 0 && orgMemberIncludeChildren ? '，含下级子组织' : '' }}）
                  </span>
                  <el-checkbox
                    v-if="selectedOrg.childCount > 0"
                    v-model="orgMemberIncludeChildren"
                    @change="loadSelectedOrgMembers()"
                  >
                    包含下级子组织成员
                  </el-checkbox>
                  <div class="filter-spacer" />
                  <el-input
                    v-model="orgMemberKeyword"
                    placeholder="在本组织内搜索姓名 / 手机"
                    clearable
                    size="small"
                    style="width: 210px"
                    @keyup.enter="loadSelectedOrgMembers()"
                    @clear="loadSelectedOrgMembers()"
                  />
                  <el-button size="small" plain :loading="loadingOrgMembers" @click="loadSelectedOrgMembers()">刷新</el-button>
                </div>

                <el-table
                  :data="pagedOrgMemberList"
                  v-loading="loadingOrgMembers"
                  border
                  stripe
                  size="small"
                  empty-text="该组织暂无成员，可点击上方「+ 在本组织录人」"
                >
                  <el-table-column label="姓名" min-width="135">
                    <template #default="{ row }">
                      <div class="person-name-row">
                        <span class="cell-strong">{{ row.personName }}</span>
                        <el-tag :type="row.workerType === 'TEMP' ? 'warning' : 'info'" size="small" effect="plain">
                          {{ row.workerType === 'TEMP' ? '临时工' : '正式' }}
                        </el-tag>
                      </div>
                      <div class="cell-sub" v-if="row.phoneNo">{{ row.phoneNo }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column prop="orgName" label="所属海康组织" min-width="175" show-overflow-tooltip />
                  <el-table-column label="电梯 / 楼层" min-width="180">
                    <template #default="{ row }">
                      <div v-if="row._elev.floorGroups.length" class="pill-group">
                        <span v-for="fg in row._elev.floorGroups.slice(0, 6)" :key="fg.label" class="access-pill pill-floor">{{ fg.label }}</span>
                        <span v-if="row._elev.elevatorLabel" class="access-pill pill-elevator">{{ row._elev.elevatorLabel }}</span>
                      </div>
                      <span v-else class="access-pill pill-empty">未配置</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="状态" width="90" align="center">
                    <template #default="{ row }">
                      <el-tag :type="grantStatusType(row.status)" size="small">{{ grantStatusLabel(row.status) }}</el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="165" fixed="right">
                    <template #default="{ row }">
                      <el-button link type="primary" size="small" @click="openGrantDialog(row)">编辑</el-button>
                      <el-button link type="warning" size="small" @click="openDiagnoseDialog({ personName: row.personName })">诊断</el-button>
                      <el-button
                        v-if="row.status === 'ACTIVE'"
                        link
                        type="danger"
                        size="small"
                        @click="handleFreezeOrRevoke(row, false)"
                      >
                        冻结
                      </el-button>
                      <el-button
                        v-else-if="row.status === 'AUTO_EXPIRED' || row.status === 'FROZEN'"
                        link
                        type="success"
                        size="small"
                        @click="handleRestore(row)"
                      >
                        恢复
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>
                <el-pagination
                  v-if="orgMemberList.length > orgMemberPage.pageSize"
                  class="pager"
                  background
                  small
                  layout="total, prev, pager, next"
                  :total="orgMemberList.length"
                  v-model:current-page="orgMemberPage.pageNo"
                  v-model:page-size="orgMemberPage.pageSize"
                />
              </div>
            </template>
            <div v-else class="empty-tip">请在左侧海康组织树中选择一个组织查看详情与成员</div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 租户账号与待审确认 -->
      <el-tab-pane name="tenantPortal">
        <template #label>
          <span>租户账号与待审确认</span>
          <el-badge v-if="pendingEnrollCount > 0" :value="pendingEnrollCount" class="tab-badge" />
        </template>

        <!-- 上半区：待审核申报队列 -->
        <div class="section-block">
          <div class="section-head">
            <div class="section-title">租户员工门禁申报 · 园区确认队列</div>
            <div class="section-actions">
              <el-select v-model="enrollReqQuery.status" style="width: 130px" @change="loadEnrollRequests()">
                <el-option label="待园区确认" value="PENDING" />
                <el-option label="全部记录" value="ALL" />
                <el-option label="已通过" value="APPROVED" />
                <el-option label="已驳回" value="REJECTED" />
              </el-select>
              <el-button
                type="success"
                :disabled="!selectedEnrollIds.length"
                :loading="batchApproving"
                @click="handleBatchApprove()"
              >
                批量确认并下发 ({{ selectedEnrollIds.length }})
              </el-button>
              <el-button plain :loading="loadingEnrollRequests" @click="loadEnrollRequests()">刷新</el-button>
            </div>
          </div>

          <el-table
            :data="enrollRequests"
            v-loading="loadingEnrollRequests"
            border
            stripe
            empty-text="暂无租户提交的员工门禁申报"
            @selection-change="onEnrollSelectionChange"
          >
            <el-table-column type="selection" width="44" :selectable="(row) => row.status === 'PENDING'" />
            <el-table-column label="人脸" width="72" align="center">
              <template #default="{ row }">
                <img
                  v-if="row.faceDataBase64"
                  :src="row.faceDataBase64"
                  class="mini-face"
                  alt="人脸"
                  @click="previewBase64Face(row)"
                />
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
            <el-table-column label="申报员工" min-width="140">
              <template #default="{ row }">
                <div class="cell-strong">{{ row.personName }}</div>
                <div class="cell-sub">{{ [row.phoneNo, row.cardNo ? `卡:${row.cardNo}` : ''].filter(Boolean).join(' · ') }}</div>
              </template>
            </el-table-column>
            <el-table-column label="申报类型 / 员工性质" width="165">
              <template #default="{ row }">
                <el-tag size="small" :type="enrollTypeTag(row.requestType)" effect="plain" style="margin-right: 4px">
                  {{ enrollTypeLabel(row.requestType) }}
                </el-tag>
                <el-tag size="small" :type="row.workerType === 'TEMP' ? 'warning' : 'info'">
                  {{ row.workerType === 'TEMP' ? '临时工' : '正式' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="所属租户 / 目标组织" min-width="190" show-overflow-tooltip>
              <template #default="{ row }">
                <div>{{ row.tenantName }}</div>
                <div class="cell-sub">组织：{{ row.orgName }}</div>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="租户备注" min-width="130" show-overflow-tooltip />
            <el-table-column prop="createTime" label="提交时间" width="160" />
            <el-table-column label="状态" width="105" align="center">
              <template #default="{ row }">
                <el-tag :type="enrollStatusType(row.status)" size="small">{{ enrollStatusLabel(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <template v-if="row.status === 'PENDING'">
                  <el-button link type="success" size="small" @click="handleApproveEnroll(row)">确认并下发</el-button>
                  <el-button link type="danger" size="small" @click="handleRejectEnroll(row)">驳回</el-button>
                </template>
                <span v-else class="cell-sub">{{ row.reviewRemark || row.reviewedBy || '-' }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <!-- 下半区：租户自助账号管理 -->
        <div class="section-block">
          <div class="section-head">
            <div class="section-title">园区租户门禁自助账号（租户登录后仅可给本企业组织录人）</div>
            <div class="section-actions">
              <el-button type="primary" @click="openTenantAccountDialog()">+ 开通租户账号</el-button>
              <el-button type="success" plain @click="copyTenantPortalUrl()">复制租户登录入口链接</el-button>
            </div>
          </div>

          <el-table :data="tenantAccounts" v-loading="loadingTenantAccounts" border stripe empty-text="暂未开通租户门禁账号">
            <el-table-column prop="tenantName" label="入驻企业" min-width="180" show-overflow-tooltip />
            <el-table-column prop="username" label="登录账号" width="150" />
            <el-table-column label="绑定门禁组织" min-width="170" show-overflow-tooltip>
              <template #default="{ row }">
                <div class="cell-strong">{{ row.orgName }}</div>
                <div class="cell-sub" v-if="row.orgFloorNames">{{ row.orgFloorNames }}</div>
              </template>
            </el-table-column>
            <el-table-column label="联系人" width="160">
              <template #default="{ row }">{{ [row.contactName, row.contactPhone].filter(Boolean).join(' / ') || '-' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="85" align="center">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                  {{ row.status === 1 ? '正常' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="lastLoginTime" label="最近登录" width="160">
              <template #default="{ row }">{{ row.lastLoginTime || '尚未登录' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="175" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openTenantAccountDialog(row)">编辑 / 改密</el-button>
                <el-button
                  link
                  :type="row.status === 1 ? 'warning' : 'success'"
                  size="small"
                  @click="handleToggleTenantAccount(row)"
                >
                  {{ row.status === 1 ? '停用' : '启用' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <!-- Tab 3: 人员权限与未打卡自动失效 -->
      <el-tab-pane label="人员权限与未打卡失效" name="permissions">
        <!-- 连续 N 天未打卡自动失效规则条 -->
        <div class="rule-bar">
          <div class="rule-bar__left">
            <span class="rule-bar__title">未打卡自动失效规则</span>
            <el-switch v-model="inactivityRuleForm.enabled" :active-value="1" :inactive-value="0" />
            <span>连续</span>
            <el-input-number v-model="inactivityRuleForm.inactiveDays" :min="1" :max="365" size="small" style="width: 105px" />
            <span>天未打卡自动失效</span>
            <el-select v-model="inactivityRuleForm.applyScope" size="small" style="width: 130px">
              <el-option label="适用全部人员" value="ALL" />
              <el-option label="仅适用临时工" value="TEMP_ONLY" />
            </el-select>
            <el-button type="primary" size="small" :loading="savingRule" @click="saveInactivityRule()">保存规则</el-button>
            <el-button type="warning" plain size="small" :loading="scanningInactivity" @click="runInactivityScan()">
              立即检测不活跃人员
            </el-button>
            <el-button
              v-if="grantStats.autoExpired > 0"
              type="success"
              size="small"
              :loading="batchRestoringExpired"
              @click="handleRestoreAllAutoExpired()"
            >
              一键恢复全部失效 ({{ grantStats.autoExpired }})
            </el-button>
          </div>
          <div v-if="inactivityRule.lastScanSummary" class="rule-bar__meta">
            最近巡检：{{ formatIsoTime(inactivityRule.lastScanTime) }} · {{ inactivityRule.lastScanSummary }}
          </div>
        </div>

        <div class="filter-bar">
          <el-button type="primary" :disabled="!overview.configured" @click="openGrantDialog()">
            + 手动配置人员权限
          </el-button>
          <el-button
            type="success"
            plain
            :loading="importingFromHik"
            :disabled="!overview.configured"
            @click="handleImportFromHik()"
          >
            一键迁入海康存量人员
          </el-button>
          <el-button type="warning" plain :disabled="!overview.configured" @click="openTenantActionDialog()">
            按企业一键冻结/恢复
          </el-button>
          <el-button plain @click="openLogDialog()">操作审计日志</el-button>

          <div class="filter-spacer" />

          <el-input
            v-model="grantQuery.keyword"
            placeholder="搜索姓名 / 手机 / 企业 / 组织"
            clearable
            style="width: 210px"
            @keyup.enter="loadGrants()"
            @clear="loadGrants()"
          />
          <el-select v-model="grantQuery.status" style="width: 135px" @change="loadGrants()">
            <el-option label="全部状态" value="ALL" />
            <el-option label="生效中" value="ACTIVE" />
            <el-option label="未打卡自动失效" value="AUTO_EXPIRED" />
            <el-option label="已冻结" value="FROZEN" />
            <el-option label="已回收" value="REVOKED" />
          </el-select>
          <el-select
            v-model="grantQuery.orgRefId"
            placeholder="按海康组织筛选（含子组织）"
            clearable
            filterable
            style="width: 240px"
            @change="loadGrants()"
          >
            <el-option
              v-for="o in managedOrgs"
              :key="o.id"
              :label="formatOrgOptionLabel(o)"
              :value="o.id"
            />
          </el-select>
          <el-select
            v-model="grantQuery.tenantRefId"
            placeholder="按企业筛选"
            clearable
            filterable
            style="width: 175px"
            @change="loadGrants()"
          >
            <el-option v-for="t in tenantPresets" :key="t.tenantId" :label="t.tenantName" :value="t.tenantId" />
          </el-select>
          <el-button type="primary" plain :loading="loadingGrants" @click="loadGrants()">查询</el-button>
        </div>

        <div class="table-card">
          <el-table :data="pagedGrantList" v-loading="loadingGrants" border stripe empty-text="暂无门禁梯控授权记录，可点击上方「一键迁入海康存量人员」或通过「组织管理」录人">
            <el-table-column label="人员" min-width="155">
              <template #default="{ row }">
                <div class="person-name-row">
                  <span class="cell-strong">{{ row.personName }}</span>
                  <el-tag :type="row.workerType === 'TEMP' ? 'warning' : 'info'" size="small" effect="plain">
                    {{ row.workerType === 'TEMP' ? '临时工' : '正式' }}
                  </el-tag>
                  <el-tag v-if="row.inactivityExempt === 1" type="success" size="small" effect="plain">免检</el-tag>
                </div>
                <div class="cell-sub" v-if="row.phoneNo">{{ row.phoneNo }}</div>
              </template>
            </el-table-column>
            <el-table-column label="组织 / 关联企业" min-width="160" show-overflow-tooltip>
              <template #default="{ row }">
                <div>{{ row.orgName || '-' }}</div>
                <div class="cell-sub" v-if="row.tenantName">{{ row.tenantName }}</div>
              </template>
            </el-table-column>
            <el-table-column label="已授权大门 / 门禁" min-width="210">
              <template #default="{ row }">
                <template v-if="row._doorPills.length > 0">
                  <el-popover
                    v-if="row._doorPills.length > 3"
                    placement="top-start"
                    :width="320"
                    trigger="hover"
                    popper-class="access-pill-popover"
                  >
                    <template #reference>
                      <div class="pill-group is-interactive">
                        <span
                          v-for="pill in row._doorPills.slice(0, 3)"
                          :key="pill.key"
                          class="access-pill"
                          :class="pill.variant === 'office' ? 'pill-office' : 'pill-door'"
                        >
                          <span class="pill-dot" />
                          <span class="pill-label">{{ pill.label }}</span>
                        </span>
                        <span class="access-pill pill-more">+{{ row._doorPills.length - 3 }}</span>
                      </div>
                    </template>
                    <div class="pill-popover-head">
                      <span>已授权大门 / 门禁</span>
                      <span class="pill-popover-count">共 {{ row._doorPills.length }} 个</span>
                    </div>
                    <div class="pill-group">
                      <span
                        v-for="pill in row._doorPills"
                        :key="pill.key"
                        class="access-pill"
                        :class="pill.variant === 'office' ? 'pill-office' : 'pill-door'"
                        :title="pill.rawName"
                      >
                        <span class="pill-dot" />
                        <span class="pill-label">{{ pill.label }}</span>
                      </span>
                    </div>
                  </el-popover>
                  <div v-else class="pill-group">
                    <span
                      v-for="pill in row._doorPills"
                      :key="pill.key"
                      class="access-pill"
                      :class="pill.variant === 'office' ? 'pill-office' : 'pill-door'"
                      :title="pill.rawName"
                    >
                      <span class="pill-dot" />
                      <span class="pill-label">{{ pill.label }}</span>
                    </span>
                  </div>
                </template>
                <span v-else class="access-pill pill-empty">未配置</span>
              </template>
            </el-table-column>
            <el-table-column label="已授权电梯 / 楼层" min-width="255">
              <template #default="{ row }">
                <template v-if="row._elev.floorGroups.length > 0">
                  <el-popover
                    v-if="row._elev.elevatorCount > 0 || row._elev.floorGroups.length > 6"
                    placement="top-start"
                    :width="350"
                    trigger="hover"
                    popper-class="access-pill-popover"
                  >
                    <template #reference>
                      <div class="pill-group is-interactive">
                        <span v-for="fg in row._elev.floorGroups.slice(0, 6)" :key="fg.label" class="access-pill pill-floor">
                          {{ fg.label }}
                        </span>
                        <span v-if="row._elev.floorGroups.length > 6" class="access-pill pill-more">
                          +{{ row._elev.floorGroups.length - 6 }}
                        </span>
                        <template v-if="row._elev.elevatorCount > 0 && row._elev.elevatorCount <= 2">
                          <span v-for="ev in row._elev.elevators" :key="ev" class="access-pill pill-elevator">
                            <span>{{ ev }}</span>
                          </span>
                        </template>
                        <span v-else-if="row._elev.elevatorCount > 2" class="access-pill pill-elevator">
                          <span>{{ row._elev.isAllElevators ? `全梯(${row._elev.elevatorCount})` : `${row._elev.elevatorCount}台梯` }}</span>
                        </span>
                      </div>
                    </template>
                    <div class="pill-popover-head">
                      <span>已授权电梯 / 楼层明细</span>
                      <span class="pill-popover-count">{{ row._elev.floorGroups.length }}层 · {{ row._elev.elevatorCount }}台梯</span>
                    </div>
                    <div class="pill-popover-rows">
                      <div v-for="fg in row._elev.floorGroups" :key="fg.label" class="pill-popover-row">
                        <span class="access-pill pill-floor">{{ fg.label }}</span>
                        <div class="pill-group">
                          <span v-for="ev in fg.elevators" :key="ev" class="access-pill pill-elevator">{{ ev }}</span>
                        </div>
                      </div>
                    </div>
                  </el-popover>
                  <div v-else class="pill-group">
                    <span v-for="fg in row._elev.floorGroups" :key="fg.label" class="access-pill pill-floor">
                      {{ fg.label }}
                    </span>
                  </div>
                </template>
                <span v-else class="access-pill pill-empty">未配置</span>
              </template>
            </el-table-column>
            <el-table-column label="最后打卡" width="155">
              <template #default="{ row }">{{ row.lastPassTime || '-' }}</template>
            </el-table-column>
            <el-table-column label="权限状态" width="130" align="center">
              <template #default="{ row }">
                <el-tooltip :content="row.autoExpireReason || grantStatusLabel(row.status)" placement="top">
                  <el-tag :type="grantStatusType(row.status)" size="small">{{ grantStatusLabel(row.status) }}</el-tag>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="215" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'AUTO_EXPIRED' || row.status === 'FROZEN'"
                  link
                  type="success"
                  size="small"
                  @click="handleRestore(row)"
                >
                  恢复权限
                </el-button>
                <el-button link type="primary" size="small" @click="openGrantDialog(row)">编辑</el-button>
                <el-button
                  v-if="row.status === 'ACTIVE'"
                  link
                  type="warning"
                  size="small"
                  @click="handleFreezeOrRevoke(row, false)"
                >
                  冻结
                </el-button>
                <el-dropdown trigger="click" @command="(cmd) => onGrantRowCmd(row, cmd)">
                  <el-button link size="small">更多</el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="diagnose">诊断该员工权限</el-dropdown-item>
                      <el-dropdown-item command="toggleWorkerType">
                        切换为{{ row.workerType === 'TEMP' ? '正式员工' : '临时工' }}
                      </el-dropdown-item>
                      <el-dropdown-item command="toggleExempt">
                        {{ row.inactivityExempt === 1 ? '取消未打卡免检' : '设为未打卡免检' }}
                      </el-dropdown-item>
                      <el-dropdown-item v-if="row.status === 'ACTIVE'" command="retrySync">重新下发至设备</el-dropdown-item>
                      <el-dropdown-item v-if="row.status !== 'REVOKED'" divided command="revoke">彻底回收权限</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            v-if="grantList.length > grantPage.pageSize"
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="grantList.length"
            v-model:current-page="grantPage.pageNo"
            v-model:page-size="grantPage.pageSize"
            :page-sizes="[20, 50, 100]"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 4: 门禁与梯控点 -->
      <el-tab-pane label="门禁与梯控点" name="doors">
        <div class="filter-bar">
          <el-input
            v-model="doorKeyword"
            placeholder="搜索门禁/梯控名称（如：物业办公室、大门、电梯）"
            clearable
            style="width: 300px"
            @keyup.enter="loadDoors()"
            @clear="loadDoors()"
          />
          <el-button type="primary" :loading="loadingDoors" @click="loadDoors()">查询</el-button>
        </div>

        <div v-loading="loadingDoors" class="door-grid">
          <div v-if="!doorList.length" class="empty-tip">
            {{ overview.configured ? '暂无匹配的门禁/梯控点' : '请先完成海康平台接入配置' }}
          </div>
          <div v-for="door in doorList" :key="door.indexCode" class="door-card">
            <div class="door-card__top">
              <div class="door-name-wrap">
                <span class="status-dot" :class="onlineDotClass(door.online)" />
                <span class="door-name" :title="door.name">{{ door.name }}</span>
              </div>
              <el-tag :type="doorStateTagType(door.doorState)" size="small" effect="light">
                {{ door.doorStateLabel }}
              </el-tag>
            </div>
            <div class="door-meta">
              <div>区域：{{ door.regionPathName || door.regionName || '未分区' }}</div>
              <div v-if="door.deviceType || door.deviceIp">
                终端：{{ door.deviceType || '门禁控制器' }}
                <span v-if="door.deviceIp">（{{ door.deviceIp }}）</span>
              </div>
              <div>
                连接状态：
                <el-tag :type="onlineTagType(door.online)" size="small" effect="plain">{{ door.onlineLabel }}</el-tag>
                <span v-if="door.online === 0" class="offline-hint">（海康平台回报离线，请核查网络/轿厢网桥）</span>
              </div>
            </div>
            <div class="door-actions">
              <el-button
                type="primary"
                size="small"
                :loading="controllingCode === door.indexCode"
                @click="confirmControl(door, 2, '远程开门')"
              >
                一键开门
              </el-button>
              <el-dropdown trigger="click" @command="(cmd) => onDoorMenuCmd(door, cmd)">
                <el-button size="small" plain>更多控制</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item :command="0">设为常开</el-dropdown-item>
                    <el-dropdown-item :command="1">远程关门</el-dropdown-item>
                    <el-dropdown-item :command="3">设为常闭</el-dropdown-item>
                    <el-dropdown-item divided command="events">查看此门通行记录</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 5: 梯控主机与楼层 -->
      <el-tab-pane label="梯控主机与楼层" name="elevators">
        <div class="filter-bar">
          <el-input
            v-model="elevatorKeyword"
            placeholder="搜索电梯名称（如：电梯1、电梯12）"
            clearable
            style="width: 260px"
            @keyup.enter="loadElevators()"
            @clear="loadElevators()"
          />
          <el-button type="primary" :loading="loadingElevators" @click="loadElevators()">查询</el-button>
          <span class="sub-tip">共 {{ elevatorList.length }} 台梯控主机，{{ elevatorFloorTotal }} 个受控楼层通道</span>
        </div>

        <div v-loading="loadingElevators" class="door-grid">
          <div v-if="!elevatorList.length" class="empty-tip">
            {{ overview.configured ? '暂无匹配的梯控主机' : '请先完成海康平台接入配置' }}
          </div>
          <div v-for="el in elevatorList" :key="el.indexCode" class="door-card">
            <div class="door-card__top">
              <div class="door-name-wrap">
                <span class="status-dot" :class="onlineDotClass(el.online)" />
                <span class="door-name">{{ el.name }}</span>
              </div>
              <el-tag :type="onlineTagType(el.online)" size="small" effect="light">
                {{ el.onlineLabel }}
              </el-tag>
            </div>
            <div class="door-meta">
              <div>型号：{{ el.deviceModel || 'DS-K2210' }} <span v-if="el.ip">（{{ el.ip }}）</span></div>
              <div>区域：{{ el.regionPathName || '梯控' }}</div>
              <div v-if="el.online === 0" class="offline-hint">海康平台回报离线：请核查电梯随行网线/轿厢无线网桥与主机供电</div>
              <div>受控楼层（{{ el.floorCount }} 层）：</div>
            </div>
            <div class="floor-tags">
              <el-tag v-for="fl in el.floors" :key="fl.indexCode" size="small" type="primary" effect="plain">
                {{ fl.name }}
              </el-tag>
              <span v-if="!el.floors?.length" class="muted">暂无楼层通道</span>
            </div>
            <div class="door-actions">
              <el-button
                type="primary"
                plain
                size="small"
                :loading="resyncingElevatorCode === el.indexCode"
                @click="handleResyncElevator(el)"
              >
                重发本梯全员权限
              </el-button>
              <el-button size="small" @click="openDiagnoseDialog({ elevatorIndexCode: el.indexCode })">
                诊断本梯
              </el-button>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 6: 海康人员库 -->
      <el-tab-pane label="海康人员库" name="persons">
        <div class="filter-bar">
          <el-button type="primary" :disabled="!overview.configured" @click="openCreatePersonDialog()">
            + 新建人员（同步海康）
          </el-button>
          <el-input
            v-model="personQuery.personName"
            placeholder="姓名"
            clearable
            style="width: 170px"
            @keyup.enter="searchPersons()"
          />
          <el-input
            v-model="personQuery.phoneNo"
            placeholder="手机号"
            clearable
            style="width: 170px"
            @keyup.enter="searchPersons()"
          />
          <el-button type="primary" plain :loading="loadingPersons" @click="searchPersons()">查询</el-button>
          <el-button @click="resetPersons()">重置</el-button>
        </div>

        <div class="table-card">
          <el-table :data="personList" v-loading="loadingPersons" border stripe>
            <el-table-column prop="personName" label="姓名" min-width="110" />
            <el-table-column prop="jobNo" label="工号 / 标识" min-width="115" show-overflow-tooltip />
            <el-table-column prop="phoneNo" label="手机号" width="130" />
            <el-table-column prop="orgPathName" label="所属组织 / 企业" min-width="210" show-overflow-tooltip>
              <template #default="{ row }">{{ row.orgPathName || row.orgName || '-' }}</template>
            </el-table-column>
            <el-table-column label="已录人脸" width="95" align="center">
              <template #default="{ row }">
                <el-tag :type="row.faceNum > 0 ? 'success' : 'info'" size="small">
                  {{ row.faceNum > 0 ? `${row.faceNum} 张` : '未录入' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="登记时间" width="165">
              <template #default="{ row }">{{ formatIsoTime(row.createTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="215" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openGrantForPerson(row)">配置权限</el-button>
                <el-button link type="success" size="small" @click="openFaceDialog(row)">上传人脸</el-button>
                <el-button link type="warning" size="small" @click="openCardDialog(row)">门禁卡</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="personTotal"
            v-model:current-page="personQuery.pageNo"
            v-model:page-size="personQuery.pageSize"
            :page-sizes="[20, 50, 100]"
            @change="loadPersons()"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 7: 实时通行记录 -->
      <el-tab-pane label="实时通行记录" name="events">
        <div class="filter-bar">
          <el-select
            v-model="eventQuery.doorIndexCode"
            placeholder="全部门禁/梯控"
            clearable
            filterable
            style="width: 210px"
          >
            <el-option v-for="d in doorList" :key="d.indexCode" :label="d.name" :value="d.indexCode" />
          </el-select>
          <el-input
            v-model="eventQuery.personName"
            placeholder="按人员姓名搜索"
            clearable
            style="width: 170px"
            @keyup.enter="searchEvents()"
          />
          <el-date-picker
            v-model="eventQuery.timeRange"
            type="datetimerange"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 340px"
          />
          <el-button type="primary" :loading="loadingEvents" @click="searchEvents()">查询</el-button>
          <el-button @click="resetEvents()">重置</el-button>
        </div>

        <div class="table-card">
          <el-table :data="eventList" v-loading="loadingEvents" border stripe>
            <el-table-column label="通行时间" width="175">
              <template #default="{ row }">{{ formatIsoTime(row.eventTime) }}</template>
            </el-table-column>
            <el-table-column prop="personName" label="人员姓名" min-width="110">
              <template #default="{ row }">{{ row.personName || '-' }}</template>
            </el-table-column>
            <el-table-column prop="orgName" label="所属企业 / 部门" min-width="190" show-overflow-tooltip />
            <el-table-column prop="doorName" label="门禁 / 梯控点" min-width="150" show-overflow-tooltip />
            <el-table-column label="认证方式" width="140">
              <template #default="{ row }">
                <el-tag :type="eventTagType(row.eventLabel)" size="small">{{ row.eventLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="inAndOutLabel" label="方向" width="70" align="center" />
            <el-table-column prop="cardNo" label="卡号" width="120" show-overflow-tooltip />
            <el-table-column label="抓拍图" width="95" fixed="right" align="center">
              <template #default="{ row }">
                <el-button
                  v-if="row.picUri && row.svrIndexCode"
                  link
                  type="primary"
                  size="small"
                  @click="previewEventPicture(row)"
                >
                  查看抓拍
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="eventTotal"
            v-model:current-page="eventQuery.pageNo"
            v-model:page-size="eventQuery.pageSize"
            :page-sizes="[20, 50, 100]"
            @change="loadEvents()"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 8: 本地门禁台账 -->
      <el-tab-pane label="本地门禁台账" name="ledger">
        <div class="filter-bar">
          <el-button type="success" plain :loading="syncing" :disabled="!overview.configured" @click="syncToLedger()">
            从海康平台同步门禁台账
          </el-button>
        </div>
        <div class="table-card">
          <el-table :data="ledgerList" v-loading="loadingLedger" border stripe>
            <el-table-column type="index" label="序号" width="65" />
            <el-table-column prop="code" label="门禁点编码" min-width="200" show-overflow-tooltip />
            <el-table-column prop="name" label="门禁名称" min-width="160" />
            <el-table-column prop="vendor" label="厂商" width="110" />
            <el-table-column prop="location" label="区域位置" min-width="180" show-overflow-tooltip />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                  {{ row.status === 1 ? '在线' : '离线' }}
                </el-tag>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="ledgerTotal"
            v-model:current-page="ledgerQuery.pageNo"
            v-model:page-size="ledgerQuery.pageSize"
            :page-sizes="[20, 50]"
            @change="loadLedger()"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 弹窗 A：新建/编辑门禁组织与默认权限模板 -->
    <el-dialog
      v-model="orgDialog.visible"
      :title="orgDialog.id ? '配置组织门禁与梯控权限模板' : '新建门禁梯控组织'"
      width="840px"
      destroy-on-close
    >
      <el-form label-width="110px">
        <el-form-item label="组织名称" required>
          <el-input v-model="orgDialog.orgName" placeholder="如：云山供应链、临时施工队、物业工程部" />
        </el-form-item>
        <el-form-item label="关联入驻企业">
          <div class="preset-row">
            <el-select
              v-model="orgDialog.tenantRefId"
              placeholder="关联园区租户可一键套用楼层梯控与合同到期日（选填）"
              clearable
              filterable
              style="flex: 1"
              @change="onOrgTenantChange"
            >
              <el-option
                v-for="t in tenantPresets"
                :key="t.tenantId"
                :label="`${t.tenantName}${t.roomNames ? `（${t.roomNames}）` : ''}`"
                :value="t.tenantId"
              />
            </el-select>
            <el-button v-if="orgSelectedTenantPreset" type="primary" plain @click="applyTenantPresetToOrg(orgSelectedTenantPreset)">
              套用楼层({{ orgSelectedTenantPreset.recommendedFloors.map((n) => `${n}F`).join('/') }})
            </el-button>
          </div>
        </el-form-item>
        <el-form-item v-if="!orgDialog.id" label="海康上级组织">
          <el-select
            v-model="orgDialog.parentHikOrgCode"
            placeholder="选择在海康哪个上级组织下新建（默认海康根组织）"
            clearable
            filterable
            style="width: 100%"
          >
            <el-option v-for="o in orgList" :key="o.orgIndexCode" :label="o.orgPathName || o.orgName" :value="o.orgIndexCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="绑定海康组织">
          <div class="preset-row">
            <el-select
              v-model="orgDialog.hikOrgIndexCode"
              placeholder="若海康已有该组织直接选择绑定；留空则自动同步在海康新建"
              clearable
              filterable
              style="flex: 1"
            >
              <el-option v-for="o in orgList" :key="o.orgIndexCode" :label="o.orgPathName || o.orgName" :value="o.orgIndexCode" />
            </el-select>
            <el-checkbox v-if="!orgDialog.hikOrgIndexCode" v-model="orgDialog.createInHikvision">同步在海康新建</el-checkbox>
          </div>
        </el-form-item>

        <el-form-item label="默认门禁点">
          <div class="picker-panel">
            <div class="picker-panel__head">
              <span>已选 <strong>{{ orgDialog.doorCodes.length }}</strong> / {{ doorList.length }} 个门禁点</span>
              <div class="picker-panel__btns">
                <el-button link type="primary" size="small" @click="orgDialog.doorCodes = doorList.map((d) => d.indexCode)">全选</el-button>
                <el-button link size="small" @click="orgDialog.doorCodes = []">清空</el-button>
              </div>
            </div>
            <el-checkbox-group v-model="orgDialog.doorCodes" class="check-grid">
              <el-checkbox v-for="d in doorList" :key="d.indexCode" :value="d.indexCode">{{ d.name }}</el-checkbox>
            </el-checkbox-group>
          </div>
        </el-form-item>

        <el-form-item label="默认电梯楼层">
          <div class="picker-panel">
            <div class="picker-panel__head">
              <span>已选 <strong>{{ orgDialog.floorCodes.length }}</strong> / {{ allFloorItems.length }} 个楼层通道</span>
              <div class="picker-panel__btns">
                <el-button link type="primary" size="small" @click="orgDialog.floorCodes = allFloorItems.map((f) => f.indexCode)">全选全部</el-button>
                <el-button link size="small" @click="orgDialog.floorCodes = []">清空</el-button>
              </div>
            </div>
            <div v-if="availableFloorNos.length" class="quick-floor-bar">
              <span class="quick-floor-label">按楼层快选（全部电梯）：</span>
              <el-button
                v-for="fno in availableFloorNos"
                :key="fno"
                size="small"
                :type="isFloorNoSelectedIn(orgDialog.floorCodes, fno) ? 'primary' : 'default'"
                :plain="!isFloorNoSelectedIn(orgDialog.floorCodes, fno)"
                @click="orgDialog.floorCodes = toggleFloorNoIn(orgDialog.floorCodes, fno)"
              >
                {{ fno }}F
              </el-button>
            </div>
            <div v-if="elevatorList.length" class="elevator-picker-list">
              <div v-for="el in elevatorList" :key="el.indexCode" class="elevator-picker-row">
                <div class="elevator-picker-name">
                  <span>{{ el.name }}</span>
                  <el-button link type="primary" size="small" @click="orgDialog.floorCodes = toggleElevatorIn(orgDialog.floorCodes, el)">
                    {{ isElevatorSelectedIn(orgDialog.floorCodes, el) ? '取消本梯' : '全选本梯' }}
                  </el-button>
                </div>
                <el-checkbox-group v-model="orgDialog.floorCodes" class="elevator-floor-checks">
                  <el-checkbox v-for="fl in el.floors" :key="fl.indexCode" :value="fl.indexCode">{{ fl.name }}</el-checkbox>
                </el-checkbox-group>
              </div>
            </div>
          </div>
        </el-form-item>

        <div class="two-col-row">
          <el-form-item label="默认人员类型">
            <el-radio-group v-model="orgDialog.defaultWorkerType">
              <el-radio value="REGULAR">正式员工</el-radio>
              <el-radio value="TEMP">临时工</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="默认有效天数">
            <el-input-number v-model="orgDialog.defaultValidDays" :min="1" :max="3650" style="width: 140px" />
          </el-form-item>
        </div>

        <div class="two-col-row">
          <el-form-item label="有效期策略">
            <el-checkbox v-model="orgDialog.followContractEnd" :true-value="1" :false-value="0">
              关联企业时优先跟随合同到期日
            </el-checkbox>
          </el-form-item>
          <el-form-item label="未打卡失效">
            <el-select v-model="orgDialog.inactivityMode" style="width: 190px">
              <el-option :label="`跟随全局规则(${inactivityRule.inactiveDays}天)`" value="global" />
              <el-option label="本组织免检" value="exempt" />
              <el-option label="自定义天数" value="custom" />
            </el-select>
            <el-input-number
              v-if="orgDialog.inactivityMode === 'custom'"
              v-model="orgDialog.inactivityCustomDays"
              :min="1"
              :max="365"
              size="small"
              style="width: 100px; margin-left: 8px"
            />
          </el-form-item>
        </div>

        <el-form-item v-if="orgDialog.id" label="同步存量成员">
          <el-checkbox v-model="orgDialog.syncToMembers">保存后同步更新本组织所有在权人员的门禁/梯控权限</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="orgDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="orgDialog.saving" @click="submitSaveOrg()">保存组织配置</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 B：按组织录入门禁人员（自动继承组织权限并下发） -->
    <el-dialog
      v-model="orgEnrollDialog.visible"
      :title="`按组织录入门禁 · ${orgEnrollDialog.orgName}`"
      width="560px"
      destroy-on-close
    >
      <div class="inherit-banner">
        <div><strong>自动继承门禁：</strong>{{ orgEnrollDialog.doorNames || '无' }}</div>
        <div><strong>自动继承梯控：</strong>{{ orgEnrollDialog.floorNames || '无' }}</div>
      </div>

      <el-form label-width="96px">
        <el-form-item label="录入方式">
          <el-radio-group v-model="orgEnrollDialog.mode">
            <el-radio value="new">新建人员并下发</el-radio>
            <el-radio value="existing">选择已有海康人员加入</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item v-if="orgEnrollDialog.mode === 'existing'" label="选择人员" required>
          <el-select
            v-model="orgEnrollDialog.existingPersonId"
            filterable
            remote
            reserve-keyword
            :remote-method="searchPersonPicker"
            :loading="loadingPersonPicker"
            placeholder="输入姓名搜索已有海康人员"
            style="width: 100%"
            @change="onPickExistingForOrg"
          >
            <el-option
              v-for="p in personPickerOptions"
              :key="p.personId"
              :label="`${p.personName}${p.phoneNo ? `（${p.phoneNo}）` : ''}`"
              :value="p.personId"
            />
          </el-select>
        </el-form-item>

        <template v-if="orgEnrollDialog.mode === 'new'">
          <el-form-item label="人员姓名" required>
            <el-input v-model="orgEnrollDialog.personName" placeholder="请输入真实姓名" />
          </el-form-item>
          <el-form-item label="手机号">
            <el-input v-model="orgEnrollDialog.phoneNo" placeholder="选填" />
          </el-form-item>
          <el-form-item label="性别">
            <el-radio-group v-model="orgEnrollDialog.gender">
              <el-radio value="1">男</el-radio>
              <el-radio value="2">女</el-radio>
            </el-radio-group>
          </el-form-item>
        </template>

        <el-form-item label="人员性质">
          <el-radio-group v-model="orgEnrollDialog.workerType">
            <el-radio value="REGULAR">正式员工</el-radio>
            <el-radio value="TEMP">临时工</el-radio>
          </el-radio-group>
          <el-checkbox v-model="orgEnrollDialog.inactivityExempt" :true-value="1" :false-value="0" style="margin-left: 16px">
            免检连续未打卡失效
          </el-checkbox>
        </el-form-item>

        <el-form-item label="门禁卡号">
          <el-input v-model="orgEnrollDialog.cardNo" placeholder="选填，填写后自动绑卡" />
        </el-form-item>

        <el-form-item label="人脸照片">
          <div class="face-upload-box">
            <input type="file" accept="image/jpeg,image/png" @change="(e) => onPickFaceFile(e, 'orgEnroll')" />
            <img v-if="orgEnrollDialog.facePreview" :src="orgEnrollDialog.facePreview" class="face-thumb" alt="人脸预览" />
          </div>
        </el-form-item>

        <el-form-item label="备注">
          <el-input v-model="orgEnrollDialog.remark" placeholder="选填，如：3天临时装卸工" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="orgEnrollDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="orgEnrollDialog.saving" @click="submitOrgEnroll()">
          确认录入并自动下发权限
        </el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 C：开通/编辑租户门禁自助账号 -->
    <el-dialog
      v-model="tenantAcctDialog.visible"
      :title="tenantAcctDialog.id ? '编辑租户门禁自助账号' : '开通租户门禁自助账号'"
      width="520px"
    >
      <el-form label-width="105px">
        <el-form-item label="入驻企业" required>
          <el-select v-model="tenantAcctDialog.tenantRefId" filterable placeholder="选择园区入驻企业" style="width: 100%">
            <el-option v-for="t in tenantPresets" :key="t.tenantId" :label="t.tenantName" :value="t.tenantId" />
          </el-select>
        </el-form-item>
        <el-form-item label="绑定门禁组织">
          <el-select
            v-model="tenantAcctDialog.orgRefId"
            clearable
            filterable
            placeholder="选择该企业所属海康组织（含其下全部楼层子组织）"
            style="width: 100%"
          >
            <el-option v-for="o in managedOrgs" :key="o.id" :label="formatOrgOptionLabel(o)" :value="o.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="登录账号" required>
          <el-input v-model="tenantAcctDialog.username" placeholder="如：yunshan_hr（3~40位）" />
        </el-form-item>
        <el-form-item :label="tenantAcctDialog.id ? '重置密码' : '初始密码'" :required="!tenantAcctDialog.id">
          <el-input
            v-model="tenantAcctDialog.password"
            type="password"
            show-password
            :placeholder="tenantAcctDialog.id ? '留空表示不修改密码' : '至少 6 位密码'"
          />
        </el-form-item>
        <el-form-item label="企业负责人">
          <el-input v-model="tenantAcctDialog.contactName" placeholder="选填" />
        </el-form-item>
        <el-form-item label="联系电话">
          <el-input v-model="tenantAcctDialog.contactPhone" placeholder="选填" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tenantAcctDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="tenantAcctDialog.saving" @click="submitTenantAccount()">保存账号</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 1：手动配置门禁与梯控权限 -->
    <el-dialog
      v-model="grantDialog.visible"
      :title="grantDialog.editingPersonId ? '编辑门禁与梯控权限' : '手动配置人员门禁与梯控权限'"
      width="820px"
      destroy-on-close
    >
      <el-form label-width="105px" class="grant-form">
        <el-form-item label="授权人员" required>
          <el-select
            v-model="grantDialog.personIds"
            multiple
            filterable
            remote
            reserve-keyword
            :remote-method="searchPersonPicker"
            :loading="loadingPersonPicker"
            :disabled="!!grantDialog.editingPersonId"
            placeholder="输入姓名搜索并选择人员（支持批量授权）"
            style="width: 100%"
          >
            <el-option
              v-for="p in personPickerOptions"
              :key="p.personId"
              :label="`${p.personName}${p.phoneNo ? `（${p.phoneNo}）` : ''}${p.orgName ? ` - ${p.orgName}` : ''}`"
              :value="p.personId"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="关联入驻企业">
          <div class="preset-row">
            <el-select
              v-model="grantDialog.tenantRefId"
              placeholder="选择企业可自动匹配租期与楼层梯控（选填）"
              clearable
              filterable
              style="flex: 1"
              @change="onSelectTenantPreset"
            >
              <el-option
                v-for="t in tenantPresets"
                :key="t.tenantId"
                :label="`${t.tenantName}${t.roomNames ? `（${t.roomNames}）` : ''}`"
                :value="t.tenantId"
              />
            </el-select>
            <el-button
              v-if="selectedTenantPreset"
              type="primary"
              plain
              @click="applyTenantPreset(selectedTenantPreset)"
            >
              套用楼层({{ selectedTenantPreset.recommendedFloors.map((n) => `${n}F`).join('/') }})与租期
            </el-button>
          </div>
        </el-form-item>

        <el-form-item label="门禁点权限">
          <div class="picker-panel">
            <div class="picker-panel__head">
              <span>已选 <strong>{{ grantDialog.doorCodes.length }}</strong> / {{ doorList.length }} 个门禁点</span>
              <div class="picker-panel__btns">
                <el-button link type="primary" size="small" @click="grantDialog.doorCodes = doorList.map((d) => d.indexCode)">全选</el-button>
                <el-button link size="small" @click="grantDialog.doorCodes = []">清空</el-button>
              </div>
            </div>
            <el-checkbox-group v-model="grantDialog.doorCodes" class="check-grid">
              <el-checkbox v-for="d in doorList" :key="d.indexCode" :value="d.indexCode">{{ d.name }}</el-checkbox>
            </el-checkbox-group>
          </div>
        </el-form-item>

        <el-form-item label="电梯楼层梯控">
          <div class="picker-panel">
            <div class="picker-panel__head">
              <span>已选 <strong>{{ grantDialog.floorCodes.length }}</strong> / {{ allFloorItems.length }} 个楼层通道</span>
              <div class="picker-panel__btns">
                <el-button link type="primary" size="small" @click="grantDialog.floorCodes = allFloorItems.map((f) => f.indexCode)">全选全部</el-button>
                <el-button link size="small" @click="grantDialog.floorCodes = []">清空</el-button>
              </div>
            </div>
            <div v-if="availableFloorNos.length" class="quick-floor-bar">
              <span class="quick-floor-label">按楼层快选（全部电梯）：</span>
              <el-button
                v-for="fno in availableFloorNos"
                :key="fno"
                size="small"
                :type="isFloorNoSelectedIn(grantDialog.floorCodes, fno) ? 'primary' : 'default'"
                :plain="!isFloorNoSelectedIn(grantDialog.floorCodes, fno)"
                @click="grantDialog.floorCodes = toggleFloorNoIn(grantDialog.floorCodes, fno)"
              >
                {{ fno }}F
              </el-button>
            </div>
            <div v-if="elevatorList.length" class="elevator-picker-list">
              <div v-for="el in elevatorList" :key="el.indexCode" class="elevator-picker-row">
                <div class="elevator-picker-name">
                  <span>{{ el.name }}</span>
                  <el-button link type="primary" size="small" @click="grantDialog.floorCodes = toggleElevatorIn(grantDialog.floorCodes, el)">
                    {{ isElevatorSelectedIn(grantDialog.floorCodes, el) ? '取消本梯' : '全选本梯' }}
                  </el-button>
                </div>
                <el-checkbox-group v-model="grantDialog.floorCodes" class="elevator-floor-checks">
                  <el-checkbox v-for="fl in el.floors" :key="fl.indexCode" :value="fl.indexCode">{{ fl.name }}</el-checkbox>
                </el-checkbox-group>
              </div>
            </div>
          </div>
        </el-form-item>

        <el-form-item label="权限有效期" required>
          <div class="date-row">
            <el-date-picker
              v-model="grantDialog.timeRange"
              type="datetimerange"
              range-separator="至"
              start-placeholder="生效时间"
              end-placeholder="到期时间"
              value-format="YYYY-MM-DD HH:mm:ss"
              style="flex: 1"
            />
            <el-button-group>
              <el-button size="small" @click="setQuickDuration(1)">1年</el-button>
              <el-button size="small" @click="setQuickDuration(3)">3年</el-button>
              <el-button size="small" @click="setQuickDuration(10)">长期</el-button>
            </el-button-group>
          </div>
        </el-form-item>

        <el-form-item label="备注">
          <el-input v-model="grantDialog.remark" placeholder="选填" />
        </el-form-item>
        <el-form-item label="硬件下发">
          <el-checkbox v-model="grantDialog.pushImmediately">保存后立即触发海康设备实时下发</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="grantDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="grantDialog.saving" @click="submitGrant()">
          {{ grantDialog.pushImmediately ? '保存并下发至设备' : '仅保存权限配置' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 2：按入驻企业一键冻结/恢复 -->
    <el-dialog v-model="tenantActionDialog.visible" title="按入驻企业一键冻结 / 恢复权限" width="480px">
      <el-form label-width="92px">
        <el-form-item label="入驻企业" required>
          <el-select v-model="tenantActionDialog.tenantRefId" filterable placeholder="选择入驻企业" style="width: 100%">
            <el-option v-for="t in tenantPresets" :key="t.tenantId" :label="t.tenantName" :value="t.tenantId" />
          </el-select>
        </el-form-item>
        <el-form-item label="执行动作" required>
          <el-radio-group v-model="tenantActionDialog.mode">
            <el-radio value="freeze">一键冻结停权（保留配置可恢复）</el-radio>
            <el-radio value="restore">一键恢复已冻结权限</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="原因备注">
          <el-input v-model="tenantActionDialog.reason" placeholder="如：逾期未缴租金/物业费暂停门禁梯控" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tenantActionDialog.visible = false">取消</el-button>
        <el-button
          :type="tenantActionDialog.mode === 'freeze' ? 'warning' : 'success'"
          :loading="tenantActionDialog.saving"
          @click="submitTenantAction()"
        >
          {{ tenantActionDialog.mode === 'freeze' ? '确认冻结该企业全部人员' : '确认恢复该企业全部人员' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 3：新建人员（同步海康） -->
    <el-dialog v-model="createPersonDialog.visible" title="新建海康人员（支持同步录人脸与绑卡）" width="540px">
      <el-form label-width="95px">
        <el-form-item label="人员姓名" required>
          <el-input v-model="createPersonDialog.personName" placeholder="请输入真实姓名" />
        </el-form-item>
        <el-form-item label="所属组织" required>
          <el-select v-model="createPersonDialog.orgIndexCode" filterable placeholder="选择海康组织机构" style="width: 100%" :loading="loadingOrgs">
            <el-option v-for="o in orgList" :key="o.orgIndexCode" :label="o.orgPathName || o.orgName" :value="o.orgIndexCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="性别">
          <el-radio-group v-model="createPersonDialog.gender">
            <el-radio value="1">男</el-radio>
            <el-radio value="2">女</el-radio>
            <el-radio value="0">未知</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="手机号"><el-input v-model="createPersonDialog.phoneNo" placeholder="选填" /></el-form-item>
        <el-form-item label="工号"><el-input v-model="createPersonDialog.jobNo" placeholder="选填" /></el-form-item>
        <el-form-item label="身份证号"><el-input v-model="createPersonDialog.certificateNo" placeholder="选填" /></el-form-item>
        <el-form-item label="门禁卡号"><el-input v-model="createPersonDialog.cardNo" placeholder="选填" /></el-form-item>
        <el-form-item label="人脸照片">
          <div class="face-upload-box">
            <input type="file" accept="image/jpeg,image/png" @change="(e) => onPickFaceFile(e, 'create')" />
            <img v-if="createPersonDialog.facePreview" :src="createPersonDialog.facePreview" class="face-thumb" alt="人脸预览" />
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createPersonDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="createPersonDialog.saving" @click="submitCreatePerson()">提交建档</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 4：上传/更新人脸 -->
    <el-dialog v-model="faceDialog.visible" :title="`上传人脸照片 · ${faceDialog.personName}`" width="440px">
      <div class="face-upload-box is-column">
        <input type="file" accept="image/jpeg,image/png" @change="(e) => onPickFaceFile(e, 'update')" />
        <img v-if="faceDialog.facePreview" :src="faceDialog.facePreview" class="face-thumb is-large" alt="人脸预览" />
      </div>
      <template #footer>
        <el-button @click="faceDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="faceDialog.saving" @click="submitUploadFace()">上传至海康</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 5：门禁卡管理 -->
    <el-dialog v-model="cardDialog.visible" :title="`门禁卡管理 · ${cardDialog.personName}`" width="560px">
      <div class="filter-bar">
        <el-input v-model="cardDialog.newCardNo" placeholder="输入门禁卡号（8~20位）" style="flex: 1" />
        <el-button type="primary" :loading="cardDialog.binding" @click="submitBindCard()">绑定新卡</el-button>
      </div>
      <el-table :data="cardDialog.cards" v-loading="cardDialog.loading" border stripe empty-text="当前未绑定门禁卡">
        <el-table-column prop="cardNo" label="卡号" min-width="160" />
        <el-table-column prop="startDate" label="生效日期" width="115" />
        <el-table-column prop="endDate" label="截止日期" width="115" />
        <el-table-column label="操作" width="95" align="center">
          <template #default="{ row }">
            <el-button link type="danger" size="small" @click="submitUnbindCard(row)">退卡解绑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 弹窗 6：海康硬件下发进度 -->
    <el-dialog v-model="progressDialog.visible" :title="`硬件下发进度 · ${progressDialog.personName}`" width="460px">
      <div v-loading="progressDialog.loading" class="progress-box">
        <div class="progress-meta">任务编号：{{ progressDialog.taskId }}</div>
        <el-progress :percentage="progressDialog.totalPercent" :status="progressDialog.isDownloadFinished ? 'success' : undefined" :stroke-width="14" />
        <div class="progress-meta">
          状态：
          <el-tag :type="progressDialog.isDownloadFinished ? 'success' : 'primary'" size="small">
            {{ progressDialog.isDownloadFinished ? '已下发完成' : '正在同步至现场设备' }}
          </el-tag>
          <span v-if="progressDialog.leftTime > 0" style="margin-left: 10px">预计剩余 {{ progressDialog.leftTime }} 秒</span>
        </div>
      </div>
      <template #footer>
        <el-button @click="progressDialog.visible = false">关闭</el-button>
        <el-button type="primary" :loading="progressDialog.loading" @click="refreshProgress()">刷新进度</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 7：权限操作审计日志 -->
    <el-dialog v-model="logDialog.visible" title="门禁与梯控权限操作审计日志" width="880px">
      <el-table :data="logDialog.list" v-loading="logDialog.loading" border stripe max-height="460">
        <el-table-column label="时间" width="165">
          <template #default="{ row }">{{ formatIsoTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column prop="personName" label="人员" width="105" />
        <el-table-column label="操作类型" width="110" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="logActionTag(row.action)">{{ logActionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="变更内容" min-width="210" show-overflow-tooltip />
        <el-table-column label="海康同步结果" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <el-tag size="small" :type="syncStatusType(row.hikStatus)" effect="plain" style="margin-right: 6px">
              {{ syncStatusLabel(row.hikStatus) }}
            </el-tag>
            <span>{{ row.hikMessage }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="operatorName" label="操作人" width="100" />
      </el-table>
      <template #footer>
        <el-button @click="logDialog.visible = false">关闭</el-button>
        <el-button type="primary" plain :loading="logDialog.loading" @click="loadLogs()">刷新</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗 8：人员 / 电梯故障一键诊断 -->
    <el-dialog v-model="diagnoseDialog.visible" title="人员 / 电梯权限故障诊断" width="880px" destroy-on-close>
      <div class="diag-search-bar">
        <el-input
          v-model="diagnoseDialog.personName"
          placeholder="输入员工姓名，如：王木宗"
          clearable
          style="width: 240px"
          @keyup.enter="runDiagnose()"
        />
        <el-select
          v-model="diagnoseDialog.elevatorIndexCode"
          placeholder="选择梯控主机（选填）"
          clearable
          filterable
          style="width: 260px"
        >
          <el-option v-for="el in elevatorList" :key="el.indexCode" :label="el.name" :value="el.indexCode" />
        </el-select>
        <el-button type="primary" :loading="diagnoseDialog.loading" @click="runDiagnose()">立即诊断</el-button>
      </div>

      <div v-loading="diagnoseDialog.loading" class="diag-body">
        <template v-if="diagnoseDialog.result">
          <div class="diag-findings">
            <div class="diag-section-title">诊断结论</div>
            <el-alert
              v-for="(msg, idx) in diagnoseDialog.result.findings || []"
              :key="idx"
              :title="msg"
              :type="msg.includes('均正常') ? 'success' : 'warning'"
              show-icon
              :closable="false"
              style="margin-bottom: 8px"
            />
          </div>

          <div v-if="(diagnoseDialog.result.persons || []).length" class="diag-section">
            <div class="diag-section-title">人员档案与海康下发排查</div>
            <div v-for="p in diagnoseDialog.result.persons" :key="p.personId" class="diag-card">
              <div class="diag-card__head">
                <div class="diag-card__who">
                  <strong>{{ p.personName }}</strong>
                  <span v-if="p.phoneNo" class="muted">{{ p.phoneNo }}</span>
                  <span v-if="p.orgName" class="muted">· {{ p.orgName }}</span>
                </div>
                <div class="diag-card__actions">
                  <el-button type="primary" size="small" @click="editPersonFromDiagnose(p)">
                    去编辑补配楼层并下发
                  </el-button>
                  <el-button
                    v-if="p.grantStatus && p.grantStatus !== 'NO_GRANT'"
                    type="success"
                    plain
                    size="small"
                    :loading="diagnoseDialog.resyncingPersonId === p.personId"
                    @click="resyncPersonFromDiagnose(p)"
                  >
                    立即重发该人员
                  </el-button>
                </div>
              </div>

              <div class="diag-kv-grid">
                <div>
                  <span class="diag-k">人脸照片：</span>
                  <el-tag :type="p.faceNum > 0 ? 'success' : 'danger'" size="small">
                    {{ p.faceNum > 0 ? `已录 ${p.faceNum} 张` : '未录入人脸' }}
                  </el-tag>
                </div>
                <div>
                  <span class="diag-k">虚拟/门禁卡：</span>
                  <el-tag :type="(p.cards || []).length ? 'success' : 'danger'" size="small">
                    {{ (p.cards || []).length ? p.cards.map((c) => c.cardNo).join('、') : '未绑卡（需重发自动补卡）' }}
                  </el-tag>
                </div>
                <div>
                  <span class="diag-k">台账状态：</span>
                  <el-tag :type="grantStatusType(p.grantStatus)" size="small">
                    {{ p.grantStatus === 'NO_GRANT' ? '台账无记录' : grantStatusLabel(p.grantStatus) }}
                  </el-tag>
                </div>
                <div>
                  <span class="diag-k">有效期至：</span>
                  <span>{{ p.endTime || '-' }}</span>
                </div>
                <div class="diag-kv-full">
                  <span class="diag-k">已配大门：</span>
                  <span>{{ p.doorNames || '未配置' }}</span>
                </div>
                <div class="diag-kv-full">
                  <span class="diag-k">已配梯控楼层：</span>
                  <span :class="!p.floorCount ? 'diag-danger-text' : ''">
                    {{ p.floorCount > 0 ? `${p.floorNames}（共 ${p.floorCount} 通道）` : '未配置任何电梯楼层' }}
                  </span>
                </div>
                <div v-if="p.lastSyncMessage" class="diag-kv-full">
                  <span class="diag-k">最近同步：</span>
                  <span>{{ p.lastSyncMessage }}</span>
                </div>
              </div>

              <div v-if="(p.hikDownloadRecords || []).length" class="diag-table-wrap">
                <div class="diag-sub-title">海康 ACPS 最近设备下发记录（前 {{ p.hikDownloadRecords.length }} 条）</div>
                <el-table :data="p.hikDownloadRecords" border size="small" max-height="200">
                  <el-table-column prop="resourceName" label="设备 / 通道" min-width="180" show-overflow-tooltip />
                  <el-table-column prop="resourceType" label="类型" width="95" />
                  <el-table-column label="下发结果" width="90" align="center">
                    <template #default="{ row }">
                      <el-tag :type="row.ok ? 'success' : 'danger'" size="small">
                        {{ row.ok ? '正常' : `异常(${row.status})` }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column prop="errorCode" label="错误码" width="120" show-overflow-tooltip />
                  <el-table-column prop="downloadTime" label="下发时间" width="165" />
                </el-table>
              </div>
            </div>
          </div>

          <div v-if="diagnoseDialog.result.elevator" class="diag-section">
            <div class="diag-section-title">梯控主机与轿厢人脸机配对排查</div>
            <div class="diag-card">
              <div class="diag-card__head">
                <div class="diag-card__who">
                  <strong>{{ diagnoseDialog.result.elevator.elevatorName }}</strong>
                  <el-tag size="small" effect="plain">
                    识别编号：{{ diagnoseDialog.result.elevator.parsedElevatorNo ?? '未识别' }}
                  </el-tag>
                  <el-tag size="small" type="info" effect="plain">
                    台账在权：{{ diagnoseDialog.result.elevator.activeGrantedPersonCount ?? 0 }} 人
                  </el-tag>
                </div>
                <el-button
                  type="primary"
                  size="small"
                  :loading="resyncingElevatorCode === diagnoseDialog.result.elevator.elevatorIndexCode"
                  @click="handleResyncElevator({ indexCode: diagnoseDialog.result.elevator.elevatorIndexCode, name: diagnoseDialog.result.elevator.elevatorName })"
                >
                  重发本梯全员权限
                </el-button>
              </div>

              <div class="diag-kv-grid">
                <div class="diag-kv-full">
                  <span class="diag-k">配对轿厢人脸机（DS-K1T770M）：</span>
                  <template v-if="(diagnoseDialog.result.elevator.pairedFaceTerminals || []).length">
                    <el-tag
                      v-for="t in diagnoseDialog.result.elevator.pairedFaceTerminals"
                      :key="t.doorIndexCode"
                      type="success"
                      size="small"
                      style="margin-right: 6px"
                    >
                      {{ t.doorName }}
                    </el-tag>
                  </template>
                  <el-tag v-else type="danger" size="small">未匹配到对应轿厢人脸机</el-tag>
                </div>
              </div>

              <div v-if="(diagnoseDialog.result.elevator.channelRecords || []).length" class="diag-table-wrap">
                <div class="diag-sub-title">海康梯控通道下发记录</div>
                <el-table :data="diagnoseDialog.result.elevator.channelRecords" border size="small" max-height="200">
                  <el-table-column prop="resourceName" label="主机 / 通道" min-width="180" show-overflow-tooltip />
                  <el-table-column prop="channelNo" label="楼层通道" width="90" align="center" />
                  <el-table-column prop="downloadResult" label="结果码" width="90" align="center" />
                  <el-table-column prop="errorCode" label="错误码" width="120" show-overflow-tooltip />
                  <el-table-column prop="downloadTime" label="下发时间" width="165" />
                </el-table>
              </div>
            </div>
          </div>
        </template>
        <div v-else class="diag-empty">请输入员工姓名或选择一台梯控主机，点击「立即诊断」实时排查海康档案、人脸、虚拟卡与设备下发状态。</div>
      </div>

      <template #footer>
        <el-button @click="diagnoseDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 抓拍图 / 人脸大图预览弹窗 -->
    <el-dialog v-model="picDialog.visible" :title="picDialog.title" width="440px" @closed="revokePicUrl">
      <div v-loading="picDialog.loading" class="pic-box">
        <img v-if="picDialog.url" :src="picDialog.url" alt="预览图" class="pic-img" />
        <div v-else-if="picDialog.error" class="pic-error">{{ picDialog.error }}</div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { accessApi, deviceApi } from '@/api/iot'

const activeTab = ref('orgs')
const loaded = ref(false)
const loadingOverview = ref(false)
const overview = reactive({
  configured: false,
  apiUrl: '',
  doorTotal: 0,
  onlineCount: 0,
  offlineCount: 0,
  personTotal: 0,
  elevatorTotal: 0,
  floorTotal: 0
})

// OpenAPI 能力探测
const probingCapabilities = ref(false)
const capabilityPanel = reactive({ visible: false, checks: [] })

// 门禁组织树管理（严格 1:1 对齐海康组织体系）
const orgKeyword = ref('')
const onlyNonEmptyOrgs = ref(false)
const loadingManagedOrgs = ref(false)
const importingOrgs = ref(false)
const managedOrgs = ref([])
const orgTreeRef = ref(null)
const selectedOrgId = ref(null)
const orgMemberKeyword = ref('')
const orgMemberIncludeChildren = ref(true)
const loadingOrgMembers = ref(false)
const orgMemberList = ref([])
const orgMemberPage = reactive({ pageNo: 1, pageSize: 15 })

const filteredManagedOrgs = computed(() => {
  const list = managedOrgs.value || []
  if (!onlyNonEmptyOrgs.value) return list
  const keep = new Set()
  const byId = new Map(list.map((o) => [o.id, o]))
  for (const o of list) {
    if (Number(o.memberTotal || 0) > 0) {
      let cur = o
      while (cur && !keep.has(cur.id)) {
        keep.add(cur.id)
        cur = cur.parentOrgId ? byId.get(cur.parentOrgId) : null
      }
    }
  }
  return list.filter((o) => keep.has(o.id))
})

const orgTreeData = computed(() => {
  const list = filteredManagedOrgs.value || []
  const nodeMap = new Map()
  for (const o of list) {
    nodeMap.set(o.id, { ...o, children: [] })
  }
  const roots = []
  for (const o of list) {
    const node = nodeMap.get(o.id)
    if (o.parentOrgId && nodeMap.has(o.parentOrgId)) {
      nodeMap.get(o.parentOrgId).children.push(node)
    } else {
      roots.push(node)
    }
  }
  return roots
})

const defaultExpandedOrgIds = computed(() => {
  return (filteredManagedOrgs.value || [])
    .filter((o) => Number(o.depth || 0) <= 1)
    .map((o) => o.id)
})

const selectedOrg = computed(() => {
  const list = managedOrgs.value || []
  return list.find((o) => o.id === selectedOrgId.value) || null
})

const selectedOrgChildren = computed(() => {
  if (!selectedOrg.value) return []
  return (managedOrgs.value || []).filter((o) => o.parentOrgId === selectedOrg.value.id)
})

const selectedOrgDoorPills = computed(() => (selectedOrg.value ? getDoorPills(selectedOrg.value) : []))
const selectedOrgElev = computed(() => (selectedOrg.value ? summarizeRowElevators(selectedOrg.value) : { floorGroups: [], elevatorLabel: '' }))

const pagedOrgMemberList = computed(() => {
  const start = (orgMemberPage.pageNo - 1) * orgMemberPage.pageSize
  return (orgMemberList.value || []).slice(start, start + orgMemberPage.pageSize).map((row) => ({
    ...row,
    _doorPills: getDoorPills(row),
    _elev: summarizeRowElevators(row)
  }))
})

function formatOrgOptionLabel(o) {
  if (!o) return ''
  const path = o.orgPathName || o.orgName || ''
  return o.memberTotal > 0 ? `${path}（${o.memberTotal}人）` : path
}

function extractOrgFloorShort(o) {
  if (!o?.floors?.length) return ''
  const nums = Array.from(new Set(o.floors.map((f) => extractFloorNumber(f)).filter((n) => n != null))).sort((a, b) => a - b)
  if (!nums.length) return ''
  if (nums.length >= 6) return '全楼层'
  return nums.map((n) => `${n}F`).join('/')
}

// 未打卡自动失效规则
const inactivityRule = reactive({ enabled: 0, inactiveDays: 7, applyScope: 'TEMP_ONLY', lastScanTime: '', lastScanSummary: '' })
const inactivityRuleForm = reactive({ enabled: 0, inactiveDays: 7, applyScope: 'TEMP_ONLY' })
const savingRule = ref(false)
const scanningInactivity = ref(false)
const batchRestoringExpired = ref(false)

// 租户账号与待审核队列
const loadingTenantAccounts = ref(false)
const tenantAccounts = ref([])
const loadingEnrollRequests = ref(false)
const enrollRequests = ref([])
const enrollReqQuery = reactive({ status: 'PENDING' })
const selectedEnrollIds = ref([])
const batchApproving = ref(false)
const pendingEnrollCount = ref(0)

// 授权台账
const loadingGrants = ref(false)
const grantList = ref([])
const importingFromHik = ref(false)
const grantPage = reactive({ pageNo: 1, pageSize: 20 })
const pagedGrantList = computed(() => {
  const start = (grantPage.pageNo - 1) * grantPage.pageSize
  return (grantList.value || []).slice(start, start + grantPage.pageSize).map((row) => ({
    ...row,
    _doorPills: getDoorPills(row),
    _elev: summarizeRowElevators(row)
  }))
})
const tenantPresets = ref([])
const grantQuery = reactive({ keyword: '', status: 'ALL', tenantRefId: undefined, orgRefId: undefined })

const grantStats = computed(() => {
  const list = grantList.value || []
  let active = 0
  let autoExpired = 0
  let frozen = 0
  for (const g of list) {
    if (g.status === 'ACTIVE') active++
    else if (g.status === 'AUTO_EXPIRED') autoExpired++
    else if (g.status === 'FROZEN') frozen++
  }
  return { total: list.length, active, autoExpired, frozen }
})

// 门禁点与梯控主机
const doorKeyword = ref('')
const loadingDoors = ref(false)
const doorList = ref([])
const controllingCode = ref('')
const syncing = ref(false)

const elevatorKeyword = ref('')
const loadingElevators = ref(false)
const elevatorList = ref([])
const elevatorFloorTotal = ref(0)
const resyncingElevatorCode = ref('')

const diagnoseDialog = reactive({
  visible: false,
  loading: false,
  personName: '',
  elevatorIndexCode: '',
  resyncingPersonId: '',
  result: null
})

// 实时通行记录
const now = new Date()
const sevenDaysAgo = new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000)
const loadingEvents = ref(false)
const eventList = ref([])
const eventTotal = ref(0)
const eventQuery = reactive({
  doorIndexCode: '',
  personName: '',
  timeRange: [sevenDaysAgo, now],
  pageNo: 1,
  pageSize: 20
})

// 海康人员库
const loadingPersons = ref(false)
const personList = ref([])
const personTotal = ref(0)
const personQuery = reactive({ personName: '', phoneNo: '', pageNo: 1, pageSize: 20 })

const loadingPersonPicker = ref(false)
const personPickerOptions = ref([])
const loadingOrgs = ref(false)
const orgList = ref([])

// 本地台账
const loadingLedger = ref(false)
const ledgerList = ref([])
const ledgerTotal = ref(0)
const ledgerQuery = reactive({ pageNo: 1, pageSize: 20 })

// 弹窗状态
const picDialog = reactive({ visible: false, title: '图片预览', loading: false, url: '', isBlob: false, error: '' })

const orgDialog = reactive({
  visible: false,
  saving: false,
  id: null,
  orgName: '',
  hikOrgIndexCode: '',
  parentHikOrgCode: '',
  tenantRefId: undefined,
  doorCodes: [],
  floorCodes: [],
  defaultValidDays: 365,
  followContractEnd: 1,
  defaultWorkerType: 'REGULAR',
  inactivityMode: 'global',
  inactivityCustomDays: 7,
  createInHikvision: true,
  syncToMembers: false
})

const orgEnrollDialog = reactive({
  visible: false,
  saving: false,
  orgId: null,
  orgName: '',
  doorNames: '',
  floorNames: '',
  mode: 'new',
  existingPersonId: '',
  personName: '',
  phoneNo: '',
  gender: '1',
  workerType: 'REGULAR',
  inactivityExempt: 0,
  cardNo: '',
  faceDataBase64: '',
  facePreview: '',
  remark: ''
})

const tenantAcctDialog = reactive({
  visible: false,
  saving: false,
  id: null,
  tenantRefId: undefined,
  orgRefId: undefined,
  username: '',
  password: '',
  contactName: '',
  contactPhone: ''
})

const grantDialog = reactive({
  visible: false,
  saving: false,
  editingPersonId: '',
  personIds: [],
  tenantRefId: undefined,
  doorCodes: [],
  floorCodes: [],
  timeRange: [],
  remark: '',
  pushImmediately: true
})

const tenantActionDialog = reactive({ visible: false, saving: false, tenantRefId: undefined, mode: 'freeze', reason: '' })

const createPersonDialog = reactive({
  visible: false, saving: false, personName: '', orgIndexCode: '', gender: '1',
  phoneNo: '', jobNo: '', certificateNo: '', cardNo: '', faceDataBase64: '', facePreview: ''
})

const faceDialog = reactive({ visible: false, saving: false, personId: '', personName: '', faceDataBase64: '', facePreview: '' })
const cardDialog = reactive({ visible: false, loading: false, binding: false, personId: '', personName: '', orgIndexCode: '', newCardNo: '', cards: [] })
const progressDialog = reactive({ visible: false, loading: false, taskId: '', personName: '', totalPercent: 0, isDownloadFinished: false, leftTime: 0 })
const logDialog = reactive({ visible: false, loading: false, list: [] })

const allFloorItems = computed(() => {
  const out = []
  for (const el of elevatorList.value || []) {
    for (const fl of el.floors || []) {
      out.push({ ...fl, elevatorName: el.name })
    }
  }
  return out
})

const availableFloorNos = computed(() => {
  const set = new Set()
  for (const fl of allFloorItems.value) {
    const fno = extractFloorNumber(fl)
    if (fno !== null) set.add(fno)
  }
  return Array.from(set).sort((a, b) => a - b)
})

const selectedTenantPreset = computed(() =>
  (tenantPresets.value || []).find((t) => t.tenantId === grantDialog.tenantRefId) || null
)

const orgSelectedTenantPreset = computed(() =>
  (tenantPresets.value || []).find((t) => t.tenantId === orgDialog.tenantRefId) || null
)

function extractFloorNumber(fl) {
  if (fl?.floorNo !== undefined && fl?.floorNo !== null && !Number.isNaN(Number(fl.floorNo))) {
    return Number(fl.floorNo)
  }
  const m = String(fl?.name || '').match(/(-?\d+)/)
  return m ? Number(m[1]) : null
}

function naturalCompare(a, b) {
  return String(a || '').localeCompare(String(b || ''), 'zh-CN', { numeric: true })
}

function formatDoorLabel(name) {
  const raw = String(name || '').trim()
  if (!raw) return '未命名门禁'
  return raw.replace(/_门_\d+$/, '').trim() || raw
}

function getDoorPills(row) {
  const list = Array.isArray(row?.doors) && row.doors.length
    ? row.doors
    : String(row?.doorNames || '')
        .split(/[、,，]/)
        .map((s) => s.trim())
        .filter(Boolean)
        .map((name, idx) => ({ indexCode: `fallback-door-${idx}`, name }))

  const rawItems = []
  const seenKey = new Set()
  for (const d of list) {
    const rawName = String(d?.name || d?.indexCode || '').trim()
    if (!rawName) continue
    const key = d?.indexCode || rawName
    if (seenKey.has(key)) continue
    seenKey.add(key)
    rawItems.push({ key, rawName, shortName: formatDoorLabel(rawName) })
  }
  const shortCounts = new Map()
  for (const it of rawItems) shortCounts.set(it.shortName, (shortCounts.get(it.shortName) || 0) + 1)
  return rawItems.map((it) => {
    const label = shortCounts.get(it.shortName) > 1 ? it.rawName.replace(/_门_(\d+)$/, ' #$1') : it.shortName
    const isOffice = /物业|办公|机房|财务|管理处/.test(it.rawName)
    return { key: it.key, label, rawName: it.rawName, variant: isOffice ? 'office' : 'gate' }
  })
}

function summarizeRowElevators(row) {
  const floors = Array.isArray(row?.floors) ? row.floors : []
  const floorMap = new Map()
  const allElevators = new Set()
  for (const fl of floors) {
    const fno = extractFloorNumber(fl)
    const label = fno !== null ? `${fno}F` : String(fl?.name || fl?.indexCode || '').trim()
    if (!label) continue
    const sortKey = fno !== null ? fno : 9999
    if (!floorMap.has(label)) floorMap.set(label, { label, floorNo: fno, sortKey, elevators: new Set() })
    const elevName = String(fl?.elevatorName || '').trim()
    if (elevName) {
      floorMap.get(label).elevators.add(elevName)
      allElevators.add(elevName)
    }
  }
  if (!floorMap.size && row?.floorNames) {
    const clean = String(row.floorNames).replace(/（共\d+通道）|\(共\d+通道\)/g, '')
    for (const part of clean.split(/[、,，]/)) {
      const lbl = part.trim()
      if (!lbl) continue
      const m = lbl.match(/(-?\d+)/)
      const fno = m ? Number(m[1]) : null
      floorMap.set(lbl, { label: lbl, floorNo: fno, sortKey: fno ?? 9999, elevators: new Set() })
    }
  }
  const floorGroups = Array.from(floorMap.values())
    .sort((a, b) => (a.sortKey !== b.sortKey ? a.sortKey - b.sortKey : naturalCompare(a.label, b.label)))
    .map((g) => ({ label: g.label, floorNo: g.floorNo, elevators: Array.from(g.elevators).sort(naturalCompare) }))
  const elevators = Array.from(allElevators).sort(naturalCompare)
  const totalParkElevators = elevatorList.value.length
  return {
    floorGroups,
    elevators,
    elevatorCount: elevators.length,
    isAllElevators: totalParkElevators > 0 && elevators.length >= totalParkElevators
  }
}

function isFloorNoSelectedIn(codes, fno) {
  const matching = allFloorItems.value.filter((fl) => extractFloorNumber(fl) === fno)
  if (!matching.length) return false
  const set = new Set(codes || [])
  return matching.every((fl) => set.has(fl.indexCode))
}

function toggleFloorNoIn(codes, fno) {
  const matchingCodes = allFloorItems.value.filter((fl) => extractFloorNumber(fl) === fno).map((fl) => fl.indexCode)
  const set = new Set(codes || [])
  const fully = matchingCodes.every((c) => set.has(c))
  if (fully) matchingCodes.forEach((c) => set.delete(c))
  else matchingCodes.forEach((c) => set.add(c))
  return Array.from(set)
}

function isElevatorSelectedIn(codes, el) {
  const list = (el.floors || []).map((f) => f.indexCode)
  if (!list.length) return false
  const set = new Set(codes || [])
  return list.every((c) => set.has(c))
}

function toggleElevatorIn(codes, el) {
  const list = (el.floors || []).map((f) => f.indexCode)
  const set = new Set(codes || [])
  const fully = list.every((c) => set.has(c))
  if (fully) list.forEach((c) => set.delete(c))
  else list.forEach((c) => set.add(c))
  return Array.from(set)
}

function pad(n) { return String(n).padStart(2, '0') }
function formatLocalDateTime(d) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}
function toHikIso(dateVal) {
  if (!dateVal) return undefined
  const d = dateVal instanceof Date ? dateVal : new Date(dateVal)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}+08:00`
}
function formatIsoTime(raw) {
  if (!raw) return '-'
  return String(raw).replace('T', ' ').replace(/(\.\d+)?([+-]\d{2}:\d{2}|Z)$/, '')
}

function onlineDotClass(online) {
  if (online === 1) return 'is-online'
  if (online === 0) return 'is-dead'
  return 'is-unknown'
}
function onlineTagType(online) {
  if (online === 1) return 'success'
  if (online === 0) return 'danger'
  return 'warning'
}
function doorStateTagType(state) {
  if (state === 1 || state === 0) return 'success'
  if (state === 3) return 'danger'
  return 'info'
}
function eventTagType(label) {
  if (!label) return 'info'
  if (label.includes('失败')) return 'danger'
  if (label.includes('通过') || label.includes('开门')) return 'success'
  return 'info'
}
function grantStatusType(st) {
  if (st === 'ACTIVE') return 'success'
  if (st === 'AUTO_EXPIRED') return 'danger'
  if (st === 'FROZEN') return 'warning'
  return 'info'
}
function grantStatusLabel(st) {
  return { ACTIVE: '生效中', AUTO_EXPIRED: '未打卡自动失效', FROZEN: '已冻结', REVOKED: '已回收' }[st] || st || '-'
}
function syncStatusType(st) {
  if (st === 'SYNCED' || st === 'SUCCESS') return 'success'
  if (st === 'CONFIGURED') return 'primary'
  if (st === 'PENDING_HIK_PERM') return 'warning'
  if (st === 'FAILED') return 'danger'
  return 'info'
}
function syncStatusLabel(st) {
  return { SYNCED: '已下发设备', SUCCESS: '成功', CONFIGURED: '已写平台', PENDING_HIK_PERM: '待开海康写权限', FAILED: '下发失败' }[st] || st || '-'
}
function logActionTag(action) {
  if (['GRANT', 'RESTORE', 'PERSON_ADD'].includes(action)) return 'success'
  if (['FREEZE', 'AUTO_EXPIRE'].includes(action)) return 'warning'
  if (['REVOKE', 'CARD_UNBIND'].includes(action)) return 'danger'
  return 'primary'
}
function logActionLabel(action) {
  return {
    GRANT: '新增授权', UPDATE: '变更权限', FREEZE: '冻结停权', AUTO_EXPIRE: '未打卡失效',
    RESTORE: '恢复权限', REVOKE: '回收权限', PERSON_ADD: '新建人员', FACE_UPLOAD: '上传人脸',
    CARD_BIND: '绑定门禁卡', CARD_UNBIND: '退卡解绑'
  }[action] || action || '-'
}
function enrollTypeTag(t) {
  if (t === 'ENROLL') return 'primary'
  if (t === 'RESTORE') return 'success'
  return 'warning'
}
function enrollTypeLabel(t) {
  return { ENROLL: '新人录入', RESTORE: '申请恢复', FREEZE: '离职停权' }[t] || t
}
function enrollStatusType(st) {
  if (st === 'APPROVED') return 'success'
  if (st === 'REJECTED') return 'danger'
  return 'warning'
}
function enrollStatusLabel(st) {
  return { PENDING: '待园区确认', APPROVED: '已通过', REJECTED: '已驳回' }[st] || st
}

// ============================================================================
// 数据加载
// ============================================================================

async function runCapabilityProbe() {
  probingCapabilities.value = true
  try {
    const res = await accessApi.capabilities()
    capabilityPanel.checks = res?.checks || []
    capabilityPanel.visible = true
    if (res?.allReadReady) ElMessage.success('海康 OpenAPI 基础与权限接口已连通')
    else ElMessage.warning('部分海康接口需核查权限，请悬停黄色标签查看')
  } finally {
    probingCapabilities.value = false
  }
}

async function loadOverview() {
  loadingOverview.value = true
  try {
    const res = await accessApi.overview()
    Object.assign(overview, res || {})
  } finally {
    loadingOverview.value = false
    loaded.value = true
  }
}

async function loadManagedOrgs() {
  loadingManagedOrgs.value = true
  try {
    const res = await accessApi.managedOrgs({ keyword: orgKeyword.value || undefined })
    managedOrgs.value = Array.isArray(res) ? res : []
    if (managedOrgs.value.length) {
      const exists = managedOrgs.value.some((o) => o.id === selectedOrgId.value)
      if (!exists) {
        selectedOrgId.value = managedOrgs.value[0].id
      }
      await loadSelectedOrgMembers()
    } else {
      selectedOrgId.value = null
      orgMemberList.value = []
    }
  } finally {
    loadingManagedOrgs.value = false
  }
}

async function loadSelectedOrgMembers() {
  if (!selectedOrgId.value) {
    orgMemberList.value = []
    return
  }
  loadingOrgMembers.value = true
  try {
    const res = await accessApi.grants({
      orgRefId: selectedOrgId.value,
      includeChildren: orgMemberIncludeChildren.value,
      keyword: orgMemberKeyword.value || undefined,
      status: 'ALL'
    })
    orgMemberList.value = Array.isArray(res) ? res : []
    orgMemberPage.pageNo = 1
  } finally {
    loadingOrgMembers.value = false
  }
}

function onSelectOrgNode(nodeData) {
  if (!nodeData?.id) return
  selectedOrgId.value = nodeData.id
  orgMemberKeyword.value = ''
  loadSelectedOrgMembers()
}

function selectOrgById(id) {
  selectedOrgId.value = id
  orgMemberKeyword.value = ''
  orgTreeRef.value?.setCurrentKey?.(id)
  loadSelectedOrgMembers()
}

async function loadInactivityRule() {
  try {
    const res = await accessApi.getInactivityRule()
    if (res) {
      Object.assign(inactivityRule, res)
      inactivityRuleForm.enabled = res.enabled ?? 1
      inactivityRuleForm.inactiveDays = res.inactiveDays ?? 7
      inactivityRuleForm.applyScope = res.applyScope || 'ALL'
    }
  } catch { /* ignore */ }
}

async function loadTenantAccounts() {
  loadingTenantAccounts.value = true
  try {
    const res = await accessApi.tenantAccounts()
    tenantAccounts.value = Array.isArray(res) ? res : []
  } finally {
    loadingTenantAccounts.value = false
  }
}

async function loadEnrollRequests() {
  loadingEnrollRequests.value = true
  try {
    const res = await accessApi.enrollRequests({ status: enrollReqQuery.status })
    enrollRequests.value = Array.isArray(res) ? res : []
    if (enrollReqQuery.status === 'PENDING') {
      pendingEnrollCount.value = enrollRequests.value.length
    } else {
      const pending = await accessApi.enrollRequests({ status: 'PENDING' })
      pendingEnrollCount.value = Array.isArray(pending) ? pending.length : 0
    }
  } finally {
    loadingEnrollRequests.value = false
  }
}

async function loadGrants() {
  loadingGrants.value = true
  try {
    const res = await accessApi.grants({
      keyword: grantQuery.keyword || undefined,
      status: grantQuery.status || undefined,
      tenantRefId: grantQuery.tenantRefId || undefined,
      orgRefId: grantQuery.orgRefId || undefined
    })
    grantList.value = Array.isArray(res) ? res : []
    grantPage.pageNo = 1
  } finally {
    loadingGrants.value = false
  }
}

async function handleImportFromHik() {
  try {
    await ElMessageBox.confirm(
      '将一次性从海康平台拉取全部存量人员档案、人脸状态、虚拟梯控卡有效期，并按组织路径与入驻企业房源自动识别楼层写入本平台台账。该操作仅落库建台账，不会改动现场电梯/门禁硬件。是否立即开始？',
      '一键迁入海康存量人员与权限',
      { confirmButtonText: '立即迁入', cancelButtonText: '取消', type: 'info' }
    )
  } catch {
    return
  }
  importingFromHik.value = true
  try {
    const res = await accessApi.importGrantsFromHik({ overwriteExisting: false })
    ElMessage.success(res?.message || '存量人员迁入完成')
    await Promise.all([loadGrants(), loadManagedOrgs()])
  } finally {
    importingFromHik.value = false
  }
}

async function loadTenantPresets() {
  try {
    const res = await accessApi.tenantPresets()
    tenantPresets.value = Array.isArray(res) ? res : []
  } catch {
    tenantPresets.value = []
  }
}

async function loadDoors() {
  if (!overview.configured) { doorList.value = []; return }
  loadingDoors.value = true
  try {
    const res = await accessApi.doors({ keyword: doorKeyword.value || undefined, pageNo: 1, pageSize: 200 })
    doorList.value = res?.list || []
  } finally {
    loadingDoors.value = false
  }
}

async function loadElevators() {
  if (!overview.configured) { elevatorList.value = []; elevatorFloorTotal.value = 0; return }
  loadingElevators.value = true
  try {
    const res = await accessApi.elevators({ keyword: elevatorKeyword.value || undefined })
    elevatorList.value = res?.list || []
    elevatorFloorTotal.value = res?.floorTotal || 0
  } finally {
    loadingElevators.value = false
  }
}

async function loadOrgs() {
  if (!overview.configured) return
  loadingOrgs.value = true
  try {
    const res = await accessApi.orgs()
    orgList.value = Array.isArray(res) ? res : []
  } finally {
    loadingOrgs.value = false
  }
}

async function searchPersonPicker(query) {
  if (!overview.configured) return
  loadingPersonPicker.value = true
  try {
    const res = await accessApi.persons({ personName: query || undefined, pageNo: 1, pageSize: 100 })
    mergePersonPickerOptions(res?.list || [])
  } finally {
    loadingPersonPicker.value = false
  }
}

function mergePersonPickerOptions(items) {
  const map = new Map(personPickerOptions.value.map((p) => [p.personId, p]))
  for (const item of items || []) {
    if (!item?.personId) continue
    map.set(item.personId, {
      personId: item.personId,
      personName: item.personName || item.personId,
      phoneNo: item.phoneNo || '',
      orgIndexCode: item.orgIndexCode || '',
      orgName: item.orgPathName || item.orgName || ''
    })
  }
  personPickerOptions.value = Array.from(map.values())
}

// ============================================================================
// 组织管理与按组织录人
// ============================================================================

async function ensureResourcesReady() {
  const tasks = []
  if (!doorList.value.length && overview.configured) tasks.push(loadDoors())
  if (!elevatorList.value.length && overview.configured) tasks.push(loadElevators())
  if (!orgList.value.length && overview.configured) tasks.push(loadOrgs())
  if (!tenantPresets.value.length) tasks.push(loadTenantPresets())
  if (tasks.length) await Promise.all(tasks)
}

async function openOrgDialog(org = null, parentOrg = null) {
  await ensureResourcesReady()
  if (org) {
    let mode = 'global'
    let customDays = inactivityRule.inactiveDays || 7
    if (org.inactivityDaysOverride === 0) mode = 'exempt'
    else if (org.inactivityDaysOverride > 0) { mode = 'custom'; customDays = org.inactivityDaysOverride }
    Object.assign(orgDialog, {
      visible: true,
      saving: false,
      id: org.id,
      orgName: org.orgName,
      hikOrgIndexCode: org.hikOrgIndexCode || '',
      parentHikOrgCode: org.parentHikOrgCode || '',
      tenantRefId: org.tenantRefId || undefined,
      doorCodes: (org.doors || []).map((d) => d.indexCode),
      floorCodes: (org.floors || []).map((f) => f.indexCode),
      defaultValidDays: org.defaultValidDays || 365,
      followContractEnd: org.followContractEnd ?? 1,
      defaultWorkerType: org.defaultWorkerType || 'REGULAR',
      inactivityMode: mode,
      inactivityCustomDays: customDays,
      createInHikvision: false,
      syncToMembers: false
    })
  } else {
    Object.assign(orgDialog, {
      visible: true,
      saving: false,
      id: null,
      orgName: '',
      hikOrgIndexCode: '',
      parentHikOrgCode: parentOrg?.hikOrgIndexCode || orgList.value[0]?.orgIndexCode || '',
      tenantRefId: parentOrg?.tenantRefId || undefined,
      doorCodes: [],
      floorCodes: [],
      defaultValidDays: 365,
      followContractEnd: 1,
      defaultWorkerType: 'REGULAR',
      inactivityMode: 'global',
      inactivityCustomDays: 7,
      createInHikvision: true,
      syncToMembers: false
    })
  }
}

function onOrgTenantChange(tenantId) {
  if (!tenantId) return
  const preset = tenantPresets.value.find((t) => t.tenantId === tenantId)
  if (!preset) return
  if (!orgDialog.orgName) orgDialog.orgName = preset.tenantName
  if (!orgDialog.floorCodes.length) applyTenantPresetToOrg(preset)
}

function applyTenantPresetToOrg(preset) {
  const targetFloors = new Set((preset.recommendedFloors || []).map((n) => Number(n)))
  const matched = allFloorItems.value.filter((fl) => targetFloors.has(extractFloorNumber(fl))).map((fl) => fl.indexCode)
  orgDialog.floorCodes = Array.from(new Set(matched))
  ElMessage.success(`已套用「${preset.tenantName}」推荐梯控楼层（${matched.length} 通道）`)
}

function buildResourcePayloads(doorCodes, floorCodes) {
  const doorSet = new Set(doorCodes || [])
  const doors = doorList.value.filter((d) => doorSet.has(d.indexCode)).map((d) => ({
    indexCode: d.indexCode, name: d.name, channelNo: d.channelNo || '1', parentIndexCode: d.parentIndexCode || ''
  }))
  const floorSet = new Set(floorCodes || [])
  const floors = allFloorItems.value.filter((f) => floorSet.has(f.indexCode)).map((f) => ({
    indexCode: f.indexCode, name: f.name, channelNo: f.channelNo || '1',
    floorNo: extractFloorNumber(f), parentIndexCode: f.parentIndexCode || '', elevatorName: f.elevatorName || ''
  }))
  return { doors, floors }
}

async function submitSaveOrg() {
  if (!orgDialog.orgName.trim()) {
    ElMessage.warning('请输入组织名称')
    return
  }
  const { doors, floors } = buildResourcePayloads(orgDialog.doorCodes, orgDialog.floorCodes)
  let inactivityDaysOverride = null
  if (orgDialog.inactivityMode === 'exempt') inactivityDaysOverride = 0
  else if (orgDialog.inactivityMode === 'custom') inactivityDaysOverride = orgDialog.inactivityCustomDays

  orgDialog.saving = true
  try {
    const res = await accessApi.saveManagedOrg({
      id: orgDialog.id,
      orgName: orgDialog.orgName.trim(),
      hikOrgIndexCode: orgDialog.hikOrgIndexCode || null,
      parentHikOrgCode: orgDialog.parentHikOrgCode || null,
      tenantRefId: orgDialog.tenantRefId || null,
      tenantName: orgSelectedTenantPreset.value?.tenantName || null,
      doors,
      floors,
      defaultValidDays: orgDialog.defaultValidDays,
      followContractEnd: orgDialog.followContractEnd,
      defaultWorkerType: orgDialog.defaultWorkerType,
      inactivityDaysOverride,
      createInHikvision: orgDialog.createInHikvision,
      syncToMembers: orgDialog.syncToMembers
    })
    ElMessage.success(res?.message || '组织配置已保存')
    orgDialog.visible = false
    await Promise.all([loadManagedOrgs(), loadGrants()])
  } finally {
    orgDialog.saving = false
  }
}

async function handleImportHikOrgs(recalcFloorTemplates = false) {
  if (recalcFloorTemplates) {
    try {
      await ElMessageBox.confirm(
        '将严格按海康组织路径（如云山快仓下的 1楼/2楼/3楼/6楼/7楼等独立子组织）重新校准各子组织的默认楼层模板，不会直接改动现场硬件。确认执行？',
        '按海康子组织校准楼层模板',
        { confirmButtonText: '确认校准', cancelButtonText: '取消', type: 'warning' }
      )
    } catch { return }
  }
  importingOrgs.value = true
  try {
    const res = await accessApi.importHikOrgs({ recalcFloorTemplates })
    ElMessage.success(res?.message || '已按海康组织同步并完成人员归属')
    await Promise.all([loadManagedOrgs(), loadGrants()])
  } finally {
    importingOrgs.value = false
  }
}

async function handleSyncOrgMembers(org) {
  if (!org) return
  let includeChildren = false
  if (org.childCount > 0) {
    try {
      await ElMessageBox.confirm(
        `「${org.orgName}」下还有 ${org.childCount} 个子组织。是否连同下级子组织成员一并同步下发本组织权限模板？（点击「仅同步本级」则只影响直属人员）`,
        '同步组织权限模板',
        {
          confirmButtonText: '包含下级子组织同步',
          cancelButtonText: '仅同步本级直属',
          distinguishCancelAndClose: true,
          type: 'warning'
        }
      )
      includeChildren = true
    } catch (action) {
      if (action !== 'cancel') return
      includeChildren = false
    }
  } else {
    try {
      await ElMessageBox.confirm(
        `确认将「${org.orgPathName || org.orgName}」的最新门禁与楼层权限模板同步下发给该组织全部在权成员？`,
        '同步组织权限模板',
        { confirmButtonText: '确认同步下发', cancelButtonText: '取消', type: 'info' }
      )
    } catch { return }
  }
  const res = await accessApi.syncOrgMembers(org.id, { includeChildren })
  ElMessage.success(res?.message || '同步完成')
  await Promise.all([loadGrants(), loadSelectedOrgMembers()])
}

async function openOrgEnrollDialog(org) {
  if (!org.doorCount && !org.floorCount) {
    ElMessage.warning(`组织「${org.orgName}」尚未配置门禁点或梯控楼层，请先点击「配置组织权限」`)
    await openOrgDialog(org)
    return
  }
  if (!personPickerOptions.value.length && overview.configured) searchPersonPicker('')
  Object.assign(orgEnrollDialog, {
    visible: true,
    saving: false,
    orgId: org.id,
    orgName: org.orgName,
    doorNames: org.doorNames,
    floorNames: org.floorNames,
    mode: 'new',
    existingPersonId: '',
    personName: '',
    phoneNo: '',
    gender: '1',
    workerType: org.defaultWorkerType || 'REGULAR',
    inactivityExempt: 0,
    cardNo: '',
    faceDataBase64: '',
    facePreview: '',
    remark: ''
  })
}

function onPickExistingForOrg(personId) {
  const p = personPickerOptions.value.find((x) => x.personId === personId)
  if (p) {
    orgEnrollDialog.personName = p.personName
    orgEnrollDialog.phoneNo = p.phoneNo
  }
}

async function submitOrgEnroll() {
  if (orgEnrollDialog.mode === 'new' && !orgEnrollDialog.personName.trim()) {
    ElMessage.warning('请输入人员姓名')
    return
  }
  if (orgEnrollDialog.mode === 'existing' && !orgEnrollDialog.existingPersonId) {
    ElMessage.warning('请选择已有海康人员')
    return
  }
  orgEnrollDialog.saving = true
  try {
    const res = await accessApi.enrollToOrg({
      orgId: orgEnrollDialog.orgId,
      existingPersonId: orgEnrollDialog.mode === 'existing' ? orgEnrollDialog.existingPersonId : null,
      personName: orgEnrollDialog.personName.trim(),
      phoneNo: orgEnrollDialog.phoneNo.trim(),
      gender: orgEnrollDialog.gender,
      workerType: orgEnrollDialog.workerType,
      inactivityExempt: orgEnrollDialog.inactivityExempt,
      cardNo: orgEnrollDialog.cardNo.trim(),
      faceDataBase64: orgEnrollDialog.faceDataBase64 || null,
      remark: orgEnrollDialog.remark.trim()
    })
    ElMessage.success(res?.message || '录入并自动赋权成功')
    orgEnrollDialog.visible = false
    await Promise.all([loadManagedOrgs(), loadGrants()])
  } finally {
    orgEnrollDialog.saving = false
  }
}

function viewOrgMembers(org) {
  grantQuery.orgRefId = org.id
  grantQuery.status = 'ALL'
  activeTab.value = 'permissions'
  loadGrants()
}

async function onOrgMenuCmd(org, cmd) {
  if (cmd === 'addChild') {
    await openOrgDialog(null, org)
  } else if (cmd === 'sync') {
    await handleSyncOrgMembers(org)
  } else if (cmd === 'account') {
    openTenantAccountDialog(null, org)
  } else if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm(`确认删除门禁组织「${org.orgName}」？`, '删除组织', { type: 'warning' })
    } catch { return }
    await accessApi.deleteManagedOrg(org.id)
    ElMessage.success('已删除组织')
    await loadManagedOrgs()
  }
}

// ============================================================================
// 连续 N 天未打卡自动失效
// ============================================================================

async function saveInactivityRule() {
  savingRule.value = true
  try {
    const res = await accessApi.saveInactivityRule({ ...inactivityRuleForm })
    Object.assign(inactivityRule, res || {})
    ElMessage.success(`规则已保存：连续 ${inactivityRule.inactiveDays} 天未打卡自动失效`)
  } finally {
    savingRule.value = false
  }
}

async function runInactivityScan() {
  scanningInactivity.value = true
  try {
    const res = await accessApi.scanInactivity()
    ElMessage.success(res?.message || '巡检完成')
    await Promise.all([loadInactivityRule(), loadGrants(), loadManagedOrgs()])
  } finally {
    scanningInactivity.value = false
  }
}

async function handleRestoreAllAutoExpired() {
  try {
    await ElMessageBox.confirm(
      `确认立即批量恢复全部 ${grantStats.value.autoExpired} 名「未打卡自动失效」员工的门禁与梯控权限，并打包下发至现场设备？`,
      '紧急一键全部恢复确认',
      { confirmButtonText: '立即全部恢复并下发', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  batchRestoringExpired.value = true
  try {
    const res = await accessApi.restoreAllAutoExpired()
    ElMessage.success(res?.message || '已全部恢复并触发硬件下发')
    await Promise.all([loadGrants(), loadManagedOrgs()])
  } finally {
    batchRestoringExpired.value = false
  }
}

function jumpToAutoExpiredList() {
  grantQuery.status = 'AUTO_EXPIRED'
  grantQuery.orgRefId = undefined
  activeTab.value = 'permissions'
  loadGrants()
}

// ============================================================================
// 租户账号与待审确认
// ============================================================================

function openTenantAccountDialog(row = null, presetOrg = null) {
  if (!tenantPresets.value.length) loadTenantPresets()
  if (row) {
    Object.assign(tenantAcctDialog, {
      visible: true,
      saving: false,
      id: row.id,
      tenantRefId: row.tenantRefId,
      orgRefId: row.orgRefId,
      username: row.username,
      password: '',
      contactName: row.contactName || '',
      contactPhone: row.contactPhone || ''
    })
  } else {
    Object.assign(tenantAcctDialog, {
      visible: true,
      saving: false,
      id: null,
      tenantRefId: presetOrg?.tenantRefId || undefined,
      orgRefId: presetOrg?.id || undefined,
      username: '',
      password: '',
      contactName: '',
      contactPhone: ''
    })
  }
}

async function submitTenantAccount() {
  if (!tenantAcctDialog.tenantRefId || !tenantAcctDialog.username.trim()) {
    ElMessage.warning('请选择入驻企业并填写登录账号')
    return
  }
  if (!tenantAcctDialog.id && (!tenantAcctDialog.password || tenantAcctDialog.password.length < 6)) {
    ElMessage.warning('请设置至少 6 位初始密码')
    return
  }
  tenantAcctDialog.saving = true
  try {
    const res = await accessApi.saveTenantAccount({
      id: tenantAcctDialog.id,
      tenantRefId: tenantAcctDialog.tenantRefId,
      orgRefId: tenantAcctDialog.orgRefId || null,
      username: tenantAcctDialog.username.trim(),
      password: tenantAcctDialog.password || null,
      contactName: tenantAcctDialog.contactName.trim(),
      contactPhone: tenantAcctDialog.contactPhone.trim()
    })
    ElMessage.success(res?.message || '租户账号已保存')
    tenantAcctDialog.visible = false
    await Promise.all([loadTenantAccounts(), loadManagedOrgs()])
  } finally {
    tenantAcctDialog.saving = false
  }
}

async function handleToggleTenantAccount(row) {
  const next = row.status === 1 ? 0 : 1
  await accessApi.toggleTenantAccount(row.id, next)
  ElMessage.success(next === 1 ? '已启用租户账号' : '已停用租户账号')
  await loadTenantAccounts()
}

async function copyTenantPortalUrl() {
  const url = `${window.location.origin}/tenant-access`
  try {
    await navigator.clipboard.writeText(url)
    ElMessage.success(`已复制租户登录入口：${url}`)
  } catch {
    ElMessage.info(`租户自助登录地址：${url}`)
  }
}

function onEnrollSelectionChange(rows) {
  selectedEnrollIds.value = (rows || []).map((r) => r.id)
}

async function handleApproveEnroll(row) {
  try {
    await ElMessageBox.confirm(
      `确认通过「${row.tenantName} - ${row.personName}」的【${enrollTypeLabel(row.requestType)}】并立即下发门禁梯控权限？`,
      '确认通过申报',
      { confirmButtonText: '确认并下发', cancelButtonText: '取消', type: 'info' }
    )
  } catch { return }
  const res = await accessApi.approveEnrollRequest(row.id, '园区后台已确认')
  ElMessage.success(res?.message || '已确认并下发')
  await Promise.all([loadEnrollRequests(), loadGrants(), loadManagedOrgs()])
}

async function handleBatchApprove() {
  if (!selectedEnrollIds.value.length) return
  batchApproving.value = true
  try {
    const res = await accessApi.batchApproveEnrollRequests(selectedEnrollIds.value, '批量确认通过')
    ElMessage.success(res?.message || '批量确认完成')
    selectedEnrollIds.value = []
    await Promise.all([loadEnrollRequests(), loadGrants(), loadManagedOrgs()])
  } finally {
    batchApproving.value = false
  }
}

async function handleRejectEnroll(row) {
  let reason = ''
  try {
    const r = await ElMessageBox.prompt(`请填写驳回「${row.personName}」申报的原因`, '驳回申报', {
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消',
      inputPlaceholder: '如：人脸照片不清晰，请重新拍摄正面照'
    })
    reason = r?.value || '资料不符合要求'
  } catch { return }
  await accessApi.rejectEnrollRequest(row.id, reason)
  ElMessage.success('已驳回申报')
  await loadEnrollRequests()
}

function previewBase64Face(row) {
  revokePicUrl()
  picDialog.title = `${row.tenantName} · ${row.personName}`
  picDialog.url = row.faceDataBase64
  picDialog.isBlob = false
  picDialog.error = ''
  picDialog.loading = false
  picDialog.visible = true
}

// ============================================================================
// 手动权限配置、冻结/恢复/回收
// ============================================================================

function setQuickDuration(years) {
  const start = new Date()
  start.setHours(0, 0, 0, 0)
  const end = new Date(start)
  end.setFullYear(end.getFullYear() + years)
  end.setHours(23, 59, 59, 0)
  grantDialog.timeRange = [formatLocalDateTime(start), formatLocalDateTime(end)]
}

async function openGrantDialog(existingGrant = null) {
  await ensureResourcesReady()
  if (!personPickerOptions.value.length && overview.configured) await searchPersonPicker('')
  if (existingGrant) {
    mergePersonPickerOptions([existingGrant])
    Object.assign(grantDialog, {
      visible: true,
      saving: false,
      editingPersonId: existingGrant.personId,
      personIds: [existingGrant.personId],
      tenantRefId: existingGrant.tenantRefId || undefined,
      doorCodes: (existingGrant.doors || []).map((d) => d.indexCode),
      floorCodes: (existingGrant.floors || []).map((f) => f.indexCode),
      timeRange: existingGrant.startTime && existingGrant.endTime ? [existingGrant.startTime, existingGrant.endTime] : [],
      remark: existingGrant.remark || '',
      pushImmediately: true
    })
    if (!grantDialog.timeRange.length) setQuickDuration(1)
  } else {
    Object.assign(grantDialog, {
      visible: true, saving: false, editingPersonId: '', personIds: [], tenantRefId: undefined,
      doorCodes: [], floorCodes: [], remark: '', pushImmediately: true
    })
    setQuickDuration(1)
  }
}

async function openGrantForPerson(personRow) {
  mergePersonPickerOptions([personRow])
  const existing = (grantList.value || []).find((g) => g.personId === personRow.personId)
  if (existing) { await openGrantDialog(existing); return }
  await openGrantDialog(null)
  grantDialog.personIds = [personRow.personId]
}

function onSelectTenantPreset(tenantId) {
  if (!tenantId) return
  const preset = tenantPresets.value.find((t) => t.tenantId === tenantId)
  if (preset && !grantDialog.floorCodes.length) applyTenantPreset(preset)
}

function applyTenantPreset(preset) {
  const targetFloors = new Set((preset.recommendedFloors || []).map((n) => Number(n)))
  const matched = allFloorItems.value.filter((fl) => targetFloors.has(extractFloorNumber(fl))).map((fl) => fl.indexCode)
  grantDialog.floorCodes = Array.from(new Set(matched))
  if (preset.contractEndDate) {
    const start = new Date()
    start.setHours(0, 0, 0, 0)
    grantDialog.timeRange = [formatLocalDateTime(start), `${preset.contractEndDate} 23:59:59`]
  }
  ElMessage.success(`已套用「${preset.tenantName}」推荐楼层（${matched.length} 通道）`)
}

async function submitGrant() {
  if (!grantDialog.personIds.length) { ElMessage.warning('请至少选择一名授权人员'); return }
  if (!grantDialog.doorCodes.length && !grantDialog.floorCodes.length) { ElMessage.warning('请至少勾选一个门禁点或电梯楼层'); return }
  if (!Array.isArray(grantDialog.timeRange) || grantDialog.timeRange.length < 2) { ElMessage.warning('请选择权限有效期'); return }

  const personMap = new Map(personPickerOptions.value.map((p) => [p.personId, p]))
  const persons = grantDialog.personIds.map((pid) => {
    const p = personMap.get(pid)
    return { personId: pid, personName: p?.personName || pid, phoneNo: p?.phoneNo || '', orgIndexCode: p?.orgIndexCode || '', orgName: p?.orgName || '' }
  })
  const { doors, floors } = buildResourcePayloads(grantDialog.doorCodes, grantDialog.floorCodes)

  grantDialog.saving = true
  try {
    const res = await accessApi.saveGrant({
      persons,
      tenantRefId: grantDialog.tenantRefId || null,
      tenantName: selectedTenantPreset.value?.tenantName || null,
      doors,
      floors,
      startTime: grantDialog.timeRange[0],
      endTime: grantDialog.timeRange[1],
      remark: grantDialog.remark,
      pushImmediately: grantDialog.pushImmediately
    })
    if (res?.syncStatus === 'SYNCED') ElMessage.success(res?.message || '权限已保存并下发')
    else ElMessage.warning(res?.message || '权限已保存，请关注海康同步状态')
    grantDialog.visible = false
    await Promise.all([loadGrants(), loadSelectedOrgMembers()])
  } finally {
    grantDialog.saving = false
  }
}

async function handleFreezeOrRevoke(row, permanentRevoke) {
  const title = permanentRevoke ? '彻底回收权限确认' : '冻结停权确认'
  const tip = permanentRevoke
    ? `确认彻底回收「${row.personName}」的全部门禁与电梯权限？`
    : `确认冻结「${row.personName}」的门禁与电梯权限？（保留配置可一键恢复）`
  let reason = ''
  try {
    const r = await ElMessageBox.prompt(tip, title, {
      confirmButtonText: permanentRevoke ? '确认回收' : '确认冻结',
      cancelButtonText: '取消',
      inputPlaceholder: '选填原因',
      type: 'warning'
    })
    reason = r?.value || ''
  } catch { return }
  const res = await accessApi.freezeOrRevoke({ personId: row.personId, permanentRevoke, reason })
  ElMessage.success(res?.message || '操作已完成')
  await Promise.all([loadGrants(), loadManagedOrgs()])
}

async function handleRestore(row) {
  try {
    await ElMessageBox.confirm(
      `确认恢复「${row.personName}」的门禁与电梯权限并重新开始计算未打卡天数？`,
      '恢复权限确认',
      { confirmButtonText: '确认恢复', cancelButtonText: '取消', type: 'info' }
    )
  } catch { return }
  const res = await accessApi.restoreGrant(row.personId)
  ElMessage.success(res?.message || '权限已恢复并下发')
  await Promise.all([loadGrants(), loadManagedOrgs()])
}

async function onGrantRowCmd(row, cmd) {
  if (cmd === 'diagnose') {
    await openDiagnoseDialog({ personName: row.personName })
  } else if (cmd === 'toggleWorkerType') {
    const next = row.workerType === 'TEMP' ? 'REGULAR' : 'TEMP'
    await accessApi.updateGrantPolicy({ personId: row.personId, workerType: next })
    ElMessage.success(`已调整为${next === 'TEMP' ? '临时工' : '正式员工'}`)
    await loadGrants()
  } else if (cmd === 'toggleExempt') {
    const next = row.inactivityExempt === 1 ? 0 : 1
    await accessApi.updateGrantPolicy({ personId: row.personId, inactivityExempt: next })
    ElMessage.success(next === 1 ? '已设为未打卡免检' : '已取消免检')
    await loadGrants()
  } else if (cmd === 'retrySync') {
    const res = await accessApi.restoreGrant(row.personId)
    ElMessage.success(res?.message || '已重新下发')
    await loadGrants()
  } else if (cmd === 'revoke') {
    await handleFreezeOrRevoke(row, true)
  }
}

async function handleResyncElevator(el) {
  if (!el?.indexCode) return
  try {
    await ElMessageBox.confirm(
      `确认向「${el.name || el.indexCode}」及其配对的轿厢人脸机分批重发全部在权人员权限？（约需 5~20 秒）`,
      '单梯全员权限重发',
      { confirmButtonText: '立即重发', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  resyncingElevatorCode.value = el.indexCode
  try {
    const res = await accessApi.resyncSingleElevator(el.indexCode)
    ElMessage.success(res?.message || '已触发该梯全员权限重发')
    if (diagnoseDialog.visible && diagnoseDialog.elevatorIndexCode === el.indexCode) {
      await runDiagnose()
    }
  } finally {
    resyncingElevatorCode.value = ''
  }
}

async function openDiagnoseDialog(opts = {}) {
  await ensureResourcesReady()
  diagnoseDialog.visible = true
  diagnoseDialog.personName = opts.personName || ''
  diagnoseDialog.elevatorIndexCode = opts.elevatorIndexCode || ''
  diagnoseDialog.result = null
  if (diagnoseDialog.personName || diagnoseDialog.elevatorIndexCode) {
    await runDiagnose()
  }
}

async function runDiagnose() {
  const personName = (diagnoseDialog.personName || '').trim()
  const elevatorIndexCode = (diagnoseDialog.elevatorIndexCode || '').trim()
  if (!personName && !elevatorIndexCode) {
    ElMessage.warning('请输入员工姓名或选择一台梯控主机')
    return
  }
  diagnoseDialog.loading = true
  try {
    diagnoseDialog.result = await accessApi.diagnose({
      personName: personName || undefined,
      elevatorIndexCode: elevatorIndexCode || undefined
    })
  } finally {
    diagnoseDialog.loading = false
  }
}

async function editPersonFromDiagnose(p) {
  diagnoseDialog.visible = false
  await openGrantForPerson({
    personId: p.personId,
    personName: p.personName,
    phoneNo: p.phoneNo,
    orgName: p.orgName
  })
}

async function resyncPersonFromDiagnose(p) {
  if (!p?.personId) return
  diagnoseDialog.resyncingPersonId = p.personId
  try {
    const res = await accessApi.restoreGrant(p.personId)
    ElMessage.success(res?.message || '已重新下发该人员权限')
    await Promise.all([loadGrants(), runDiagnose()])
  } finally {
    diagnoseDialog.resyncingPersonId = ''
  }
}

function openTenantActionDialog() {
  if (!tenantPresets.value.length) loadTenantPresets()
  Object.assign(tenantActionDialog, { visible: true, saving: false, tenantRefId: undefined, mode: 'freeze', reason: '' })
}

async function submitTenantAction() {
  if (!tenantActionDialog.tenantRefId) { ElMessage.warning('请选择入驻企业'); return }
  tenantActionDialog.saving = true
  try {
    const payload = { tenantRefId: tenantActionDialog.tenantRefId, reason: tenantActionDialog.reason }
    const res = tenantActionDialog.mode === 'freeze' ? await accessApi.freezeTenant(payload) : await accessApi.restoreTenant(payload)
    ElMessage.success(res?.message || '批量操作已执行')
    tenantActionDialog.visible = false
    await Promise.all([loadGrants(), loadManagedOrgs()])
  } finally {
    tenantActionDialog.saving = false
  }
}

// ============================================================================
// 海康人员建档、人脸压缩上传、门禁卡、进度与日志
// ============================================================================

async function openCreatePersonDialog() {
  if (!orgList.value.length) await loadOrgs()
  Object.assign(createPersonDialog, {
    visible: true, saving: false, personName: '', orgIndexCode: orgList.value[0]?.orgIndexCode || '',
    gender: '1', phoneNo: '', jobNo: '', certificateNo: '', cardNo: '', faceDataBase64: '', facePreview: ''
  })
}

async function compressImageToBase64(file) {
  const dataUrl = await new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result || ''))
    reader.onerror = () => reject(new Error('读取图片失败'))
    reader.readAsDataURL(file)
  })
  const img = await new Promise((resolve, reject) => {
    const el = new Image()
    el.onload = () => resolve(el)
    el.onerror = () => reject(new Error('解析图片失败'))
    el.src = dataUrl
  })
  const maxDim = 640
  let { width, height } = img
  if (width > maxDim || height > maxDim) {
    const ratio = Math.min(maxDim / width, maxDim / height)
    width = Math.round(width * ratio)
    height = Math.round(height * ratio)
  }
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  canvas.getContext('2d').drawImage(img, 0, 0, width, height)
  let quality = 0.85
  let compressed = canvas.toDataURL('image/jpeg', quality)
  while (compressed.length > 240000 && quality > 0.4) {
    quality -= 0.1
    compressed = canvas.toDataURL('image/jpeg', quality)
  }
  return compressed
}

async function onPickFaceFile(event, mode) {
  const file = event?.target?.files?.[0]
  if (!file) return
  try {
    const compressed = await compressImageToBase64(file)
    if (mode === 'create') {
      createPersonDialog.faceDataBase64 = compressed
      createPersonDialog.facePreview = compressed
    } else if (mode === 'orgEnroll') {
      orgEnrollDialog.faceDataBase64 = compressed
      orgEnrollDialog.facePreview = compressed
    } else {
      faceDialog.faceDataBase64 = compressed
      faceDialog.facePreview = compressed
    }
  } catch (e) {
    ElMessage.error(e?.message || '处理人脸图片失败')
  }
}

async function submitCreatePerson() {
  if (!createPersonDialog.personName.trim()) { ElMessage.warning('请输入人员姓名'); return }
  createPersonDialog.saving = true
  try {
    const res = await accessApi.createPerson({
      personName: createPersonDialog.personName.trim(),
      orgIndexCode: createPersonDialog.orgIndexCode,
      gender: createPersonDialog.gender,
      phoneNo: createPersonDialog.phoneNo.trim(),
      jobNo: createPersonDialog.jobNo.trim(),
      certificateNo: createPersonDialog.certificateNo.trim(),
      cardNo: createPersonDialog.cardNo.trim(),
      faceDataBase64: createPersonDialog.faceDataBase64 || null
    })
    ElMessage.success(`建档成功：${res?.personName || createPersonDialog.personName}`)
    createPersonDialog.visible = false
    await Promise.all([loadPersons(), searchPersonPicker('')])
  } finally {
    createPersonDialog.saving = false
  }
}

function openFaceDialog(personRow) {
  Object.assign(faceDialog, { visible: true, saving: false, personId: personRow.personId, personName: personRow.personName, faceDataBase64: '', facePreview: '' })
}

async function submitUploadFace() {
  if (!faceDialog.faceDataBase64) { ElMessage.warning('请先选择人脸照片'); return }
  faceDialog.saving = true
  try {
    const res = await accessApi.uploadFace({ personId: faceDialog.personId, personName: faceDialog.personName, faceDataBase64: faceDialog.faceDataBase64 })
    ElMessage.success(res?.message || '人脸已上传')
    faceDialog.visible = false
    await loadPersons()
  } finally {
    faceDialog.saving = false
  }
}

async function openCardDialog(personRow) {
  Object.assign(cardDialog, { visible: true, loading: true, binding: false, personId: personRow.personId, personName: personRow.personName, orgIndexCode: personRow.orgIndexCode || '', newCardNo: '', cards: [] })
  try {
    const res = await accessApi.personCards(personRow.personId)
    cardDialog.cards = Array.isArray(res) ? res : []
  } finally {
    cardDialog.loading = false
  }
}

async function submitBindCard() {
  if (!cardDialog.newCardNo.trim()) { ElMessage.warning('请输入门禁卡号'); return }
  cardDialog.binding = true
  try {
    const res = await accessApi.bindCard({ personId: cardDialog.personId, personName: cardDialog.personName, orgIndexCode: cardDialog.orgIndexCode, cardNo: cardDialog.newCardNo.trim() })
    ElMessage.success(res?.message || '绑定成功')
    cardDialog.newCardNo = ''
    cardDialog.cards = await accessApi.personCards(cardDialog.personId)
  } finally {
    cardDialog.binding = false
  }
}

async function submitUnbindCard(cardRow) {
  try {
    await ElMessageBox.confirm(`确认对卡号「${cardRow.cardNo}」执行退卡解绑？`, '退卡确认', { type: 'warning' })
  } catch { return }
  const res = await accessApi.unbindCard({ personId: cardDialog.personId, personName: cardDialog.personName, cardNo: cardRow.cardNo })
  ElMessage.success(res?.message || '门禁卡已解绑')
  cardDialog.cards = await accessApi.personCards(cardDialog.personId)
}

async function openProgressDialog(taskId, personName) {
  progressDialog.taskId = taskId
  progressDialog.personName = personName || ''
  progressDialog.visible = true
  await refreshProgress()
}

async function refreshProgress() {
  if (!progressDialog.taskId) return
  progressDialog.loading = true
  try {
    const res = await accessApi.downloadProgress(progressDialog.taskId)
    progressDialog.totalPercent = Number(res?.totalPercent || 0)
    progressDialog.isDownloadFinished = Boolean(res?.isDownloadFinished)
    progressDialog.leftTime = Number(res?.leftTime || 0)
  } finally {
    progressDialog.loading = false
  }
}

async function openLogDialog() { logDialog.visible = true; await loadLogs() }
async function loadLogs() {
  logDialog.loading = true
  try {
    const res = await accessApi.grantLogs({ limit: 80 })
    logDialog.list = Array.isArray(res) ? res : []
  } finally {
    logDialog.loading = false
  }
}

// 远程控制、通行记录、人员库、本地台账
async function confirmControl(door, controlType, actionLabel) {
  try {
    await ElMessageBox.confirm(`确认对「${door.name}」执行【${actionLabel}】操作？`, '远程门禁控制确认', { type: 'warning' })
  } catch { return }
  controllingCode.value = door.indexCode
  try {
    const res = await accessApi.controlDoor({ doorIndexCode: door.indexCode, controlType })
    ElMessage.success(res?.message || `${door.name}：${actionLabel}指令已下发`)
    await loadDoors()
  } finally {
    controllingCode.value = ''
  }
}

function onDoorMenuCmd(door, cmd) {
  if (cmd === 'events') {
    eventQuery.doorIndexCode = door.indexCode
    eventQuery.pageNo = 1
    activeTab.value = 'events'
    loadEvents()
    return
  }
  const labels = { 0: '设为常开', 1: '远程关门', 2: '远程开门', 3: '设为常闭' }
  confirmControl(door, Number(cmd), labels[cmd] || '远程控制')
}

async function loadEvents() {
  if (!overview.configured) { eventList.value = []; eventTotal.value = 0; return }
  loadingEvents.value = true
  try {
    const range = eventQuery.timeRange || []
    const res = await accessApi.events({
      doorIndexCode: eventQuery.doorIndexCode || undefined,
      personName: eventQuery.personName || undefined,
      startTime: range[0] ? toHikIso(range[0]) : undefined,
      endTime: range[1] ? toHikIso(range[1]) : undefined,
      pageNo: eventQuery.pageNo,
      pageSize: eventQuery.pageSize
    })
    eventList.value = res?.list || []
    eventTotal.value = res?.total || 0
  } finally {
    loadingEvents.value = false
  }
}
function searchEvents() { eventQuery.pageNo = 1; loadEvents() }
function resetEvents() {
  const n = new Date()
  Object.assign(eventQuery, { doorIndexCode: '', personName: '', timeRange: [new Date(n.getTime() - 7 * 24 * 60 * 60 * 1000), n], pageNo: 1 })
  loadEvents()
}

function revokePicUrl() {
  if (picDialog.url && picDialog.isBlob) URL.revokeObjectURL(picDialog.url)
  picDialog.url = ''
  picDialog.isBlob = false
}

async function previewEventPicture(row) {
  revokePicUrl()
  picDialog.title = `${row.personName || '访客/人员'} · ${row.doorName || '门禁抓拍'}`
  picDialog.error = ''
  picDialog.loading = true
  picDialog.visible = true
  try {
    const resp = await accessApi.eventPictureBlob({ svrIndexCode: row.svrIndexCode, picUri: row.picUri })
    const blob = resp?.data
    if (!blob || (blob.type && blob.type.includes('json'))) {
      picDialog.error = '抓拍图片暂不可访问（园区图片服务端口可能未映射至公网）'
    } else {
      picDialog.url = URL.createObjectURL(blob)
      picDialog.isBlob = true
    }
  } catch (e) {
    picDialog.error = e?.message || '抓拍图片加载失败'
  } finally {
    picDialog.loading = false
  }
}

async function loadPersons() {
  if (!overview.configured) { personList.value = []; personTotal.value = 0; return }
  loadingPersons.value = true
  try {
    const res = await accessApi.persons({
      personName: personQuery.personName || undefined,
      phoneNo: personQuery.phoneNo || undefined,
      pageNo: personQuery.pageNo,
      pageSize: personQuery.pageSize
    })
    personList.value = res?.list || []
    personTotal.value = res?.total || 0
    mergePersonPickerOptions(personList.value)
  } finally {
    loadingPersons.value = false
  }
}
function searchPersons() { personQuery.pageNo = 1; loadPersons() }
function resetPersons() { Object.assign(personQuery, { personName: '', phoneNo: '', pageNo: 1 }); loadPersons() }

async function loadLedger() {
  loadingLedger.value = true
  try {
    const res = await deviceApi.page({ ...ledgerQuery, category: '门禁' })
    ledgerList.value = res?.records || []
    ledgerTotal.value = res?.total || 0
  } finally {
    loadingLedger.value = false
  }
}

async function syncToLedger() {
  syncing.value = true
  try {
    const res = await accessApi.sync({})
    ElMessage.success(`同步完成：新增 ${res?.created || 0} 个，更新 ${res?.updated || 0} 个`)
    await loadLedger()
  } finally {
    syncing.value = false
  }
}

function onTabChange(name) {
  if (name === 'orgs') loadManagedOrgs()
  if (name === 'tenantPortal') { loadEnrollRequests(); loadTenantAccounts() }
  if (name === 'permissions') { loadGrants(); loadInactivityRule() }
  if (name === 'doors' && !doorList.value.length && overview.configured) loadDoors()
  if (name === 'elevators' && !elevatorList.value.length && overview.configured) loadElevators()
  if (name === 'events' && !eventList.value.length && overview.configured) loadEvents()
  if (name === 'persons' && !personList.value.length && overview.configured) loadPersons()
  if (name === 'ledger') loadLedger()
}

async function reloadAll() {
  await Promise.all([
    loadOverview(),
    loadManagedOrgs(),
    loadGrants(),
    loadInactivityRule(),
    loadTenantPresets(),
    loadTenantAccounts(),
    loadEnrollRequests()
  ])
  if (overview.configured) {
    await Promise.all([loadDoors(), loadElevators()])
    if (activeTab.value === 'events') await loadEvents()
    if (activeTab.value === 'persons') await loadPersons()
  }
  if (activeTab.value === 'ledger') await loadLedger()
}

onMounted(reloadAll)
onUnmounted(revokePicUrl)
</script>

<style scoped>
.access-center {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.page-title {
  margin: 0 0 6px;
  font-size: 18px;
  font-weight: 600;
}
.header-sub {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.sub-tip {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.header-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.capability-bar {
  background: var(--el-bg-color, #fff);
  border: 1px solid #bfdbfe;
  border-radius: 10px;
  padding: 10px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.emergency-restore-bar {
  background: #fef2f2;
  border: 1px solid #fecaca;
  border-radius: 10px;
  padding: 12px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.emergency-restore-bar__text {
  font-size: 13px;
  color: #991b1b;
}
.emergency-restore-bar__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.capability-bar__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.capability-bar__title {
  font-size: 13px;
  font-weight: 600;
  color: #1e3a8a;
}
.capability-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.stat-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
}
.stat-label {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.stat-value {
  margin-top: 6px;
  font-size: 24px;
  font-weight: 700;
  color: var(--el-text-color-primary, #0f172a);
}
.stat-value.is-success { color: #16a34a; }
.stat-value.is-primary { color: #2563eb; }
.stat-inline-danger {
  font-size: 14px;
  color: #dc2626;
  margin-left: 4px;
}
.stat-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.tab-badge {
  margin-left: 6px;
  vertical-align: middle;
}
.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.filter-spacer {
  flex: 1;
  min-width: 12px;
}
.org-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(360px, 1fr));
  gap: 12px;
  min-height: 120px;
}
.org-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.org-card:hover {
  border-color: #93c5fd;
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.08);
}
.org-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}
.org-card__title-wrap {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.org-card__name {
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}
.org-path-line {
  font-size: 12px;
  color: #64748b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  margin-top: -4px;
}
.org-card__counts {
  display: flex;
  gap: 4px;
  flex-shrink: 0;
}
.org-card__body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  color: #475569;
}
.org-perm-line {
  display: flex;
  gap: 4px;
  line-height: 1.5;
}
.org-perm-label {
  color: #64748b;
  flex-shrink: 0;
}
.org-perm-val {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.org-card__actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid #f1f5f9;
  margin-top: auto;
}
.section-block {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
  margin-bottom: 14px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  color: #0f172a;
}
.section-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.mini-face {
  width: 40px;
  height: 40px;
  object-fit: cover;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid #cbd5e1;
}
.rule-bar {
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 10px;
  padding: 10px 14px;
  margin-bottom: 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.rule-bar__left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 13px;
  color: #78350f;
}
.rule-bar__title {
  font-weight: 600;
}
.rule-bar__meta {
  font-size: 12px;
  color: #92400e;
}
.person-name-row {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}
.cell-strong {
  font-weight: 600;
  color: var(--el-text-color-primary, #0f172a);
}
.cell-sub {
  font-size: 12px;
  color: #64748b;
  margin-top: 2px;
}
.resource-summary {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.resource-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: #475569;
}
.sync-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.preset-row, .date-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}
.two-col-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.inherit-banner {
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 14px;
  font-size: 12px;
  color: #1e3a8a;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.picker-panel {
  width: 100%;
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 8px;
  padding: 10px 12px;
  background: #fafafa;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.picker-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #475569;
}
.picker-panel__btns {
  display: flex;
  gap: 6px;
}
.check-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px 10px;
  max-height: 150px;
  overflow-y: auto;
}
.quick-floor-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 8px;
  background: #eff6ff;
  border-radius: 6px;
}
.quick-floor-label {
  font-size: 12px;
  font-weight: 600;
  color: #1d4ed8;
}
.elevator-picker-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 210px;
  overflow-y: auto;
  padding-right: 4px;
}
.elevator-picker-row {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 6px;
  padding: 8px 10px;
}
.elevator-picker-name {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 4px;
}
.elevator-floor-checks {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}
.face-upload-box {
  display: flex;
  align-items: center;
  gap: 12px;
}
.face-upload-box.is-column {
  flex-direction: column;
  align-items: flex-start;
}
.face-thumb {
  width: 72px;
  height: 72px;
  object-fit: cover;
  border-radius: 8px;
  border: 1px solid #cbd5e1;
}
.face-thumb.is-large {
  width: 160px;
  height: 160px;
}
.progress-box {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 8px 0;
}
.progress-meta {
  font-size: 13px;
  color: #334155;
  display: flex;
  align-items: center;
}
.floor-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--el-border-color-extra-light, #f1f5f9);
}
.door-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 12px;
  min-height: 120px;
}
.door-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  transition: box-shadow 0.2s ease, border-color 0.2s ease;
}
.door-card:hover {
  border-color: #93c5fd;
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.08);
}
.door-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.door-name-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.status-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  flex-shrink: 0;
}
.status-dot.is-online { background: #16a34a; }
.status-dot.is-dead { background: #dc2626; }
.status-dot.is-unknown { background: #f59e0b; }
.offline-hint {
  color: #dc2626;
  font-size: 12px;
}
.door-name {
  font-weight: 600;
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.door-meta {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  display: flex;
  flex-direction: column;
  gap: 4px;
  line-height: 1.5;
}
.door-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 6px;
  border-top: 1px solid var(--el-border-color-extra-light, #f1f5f9);
}
.empty-tip {
  grid-column: 1 / -1;
  text-align: center;
  color: #94a3b8;
  padding: 40px 12px;
  font-size: 13px;
}
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}
.muted {
  color: #94a3b8;
}
.pic-box {
  min-height: 220px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.pic-img {
  max-width: 100%;
  max-height: 360px;
  border-radius: 8px;
}
.pic-error {
  color: #64748b;
  font-size: 13px;
  text-align: center;
  line-height: 1.6;
  padding: 16px;
}
.diag-search-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.diag-body {
  min-height: 120px;
}
.diag-empty {
  padding: 36px 12px;
  text-align: center;
  color: #94a3b8;
  font-size: 13px;
}
.diag-section {
  margin-top: 14px;
}
.diag-section-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  margin-bottom: 8px;
}
.diag-card {
  border: 1px solid var(--el-border-color-lighter, #e2e8f0);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 10px;
  background: #f8fafc;
}
.diag-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.diag-card__who {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 14px;
}
.diag-card__actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.diag-kv-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px 14px;
  font-size: 13px;
  color: #334155;
}
.diag-kv-full {
  grid-column: 1 / -1;
}
.diag-k {
  color: #64748b;
}
.diag-danger-text {
  color: #dc2626;
  font-weight: 600;
}
.diag-table-wrap {
  margin-top: 10px;
}
.diag-sub-title {
  font-size: 12px;
  color: #64748b;
  margin-bottom: 6px;
}
.org-tree-workspace {
  display: grid;
  grid-template-columns: 310px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}
.org-tree-pane {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e2e8f0);
  border-radius: 10px;
  padding: 10px;
  max-height: 680px;
  overflow-y: auto;
}
.org-tree-pane__head {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  padding: 4px 6px 10px;
  border-bottom: 1px solid #f1f5f9;
  margin-bottom: 6px;
}
.tree-node-row {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding-right: 4px;
}
.tree-node-name {
  font-size: 13px;
  color: #1e293b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tree-node-meta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.tree-floor-chip {
  font-size: 11px;
  padding: 1px 5px;
  border-radius: 4px;
  background: #ecfdf5;
  color: #047857;
  font-weight: 500;
}
.tree-count-chip {
  font-size: 11px;
  min-width: 22px;
  text-align: center;
  padding: 1px 5px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 600;
}
.tree-count-chip.is-zero {
  background: #f1f5f9;
  color: #94a3b8;
  font-weight: 400;
}
.org-detail-pane {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e2e8f0);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.org-detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid #f1f5f9;
}
.org-detail-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.org-detail-name {
  font-size: 16px;
  font-weight: 600;
  color: #0f172a;
}
.org-detail-path {
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
}
.org-detail-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.org-perm-strip {
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
}
.org-perm-strip__item {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}
.sub-org-section__title {
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  margin-bottom: 8px;
}
.sub-org-chips {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 8px;
}
.sub-org-card {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 8px 10px;
  cursor: pointer;
  background: #ffffff;
  transition: border-color 0.15s, background-color 0.15s;
}
.sub-org-card:hover {
  border-color: #3b82f6;
  background: #f8fafc;
}
.sub-org-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.sub-org-card__name {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sub-org-card__floors {
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.org-members-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.org-members-title {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
}

@media (max-width: 960px) {
  .org-tree-workspace { grid-template-columns: 1fr; }
  .org-tree-pane { max-height: 320px; }
}

@media (max-width: 768px) {
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .org-grid { grid-template-columns: 1fr; }
  .two-col-row { grid-template-columns: 1fr; }
  .check-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>

<style>
.access-center .pill-group,
.access-pill-popover .pill-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
}
.access-center .pill-group.is-interactive { cursor: pointer; }
.access-center .access-pill,
.access-pill-popover .access-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 23px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  border: 1px solid transparent;
}
.access-center .pill-dot,
.access-pill-popover .pill-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex-shrink: 0;
}
.access-center .pill-label,
.access-pill-popover .pill-label {
  max-width: 132px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.access-center .pill-door,
.access-pill-popover .pill-door { background: #eff6ff; border-color: #bfdbfe; color: #1d4ed8; }
.access-center .pill-door .pill-dot,
.access-pill-popover .pill-door .pill-dot { background: #2563eb; }
.access-center .pill-office,
.access-pill-popover .pill-office { background: #eef2ff; border-color: #c7d2fe; color: #4338ca; }
.access-center .pill-office .pill-dot,
.access-pill-popover .pill-office .pill-dot { background: #6366f1; }
.access-center .pill-floor,
.access-pill-popover .pill-floor {
  min-width: 34px;
  justify-content: center;
  padding: 0 8px;
  background: #ecfdf5;
  border-color: #a7f3d0;
  color: #047857;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.access-center .pill-elevator,
.access-pill-popover .pill-elevator { background: #f0fdfa; border-color: #99f6e4; color: #0f766e; }
.access-center .pill-more,
.access-pill-popover .pill-more { background: #f1f5f9; border-color: #cbd5e1; color: #475569; font-weight: 600; }
.access-center .pill-empty,
.access-pill-popover .pill-empty { background: #f8fafc; border: 1px dashed #cbd5e1; color: #94a3b8; font-weight: 400; }
.access-pill-popover { padding: 12px 14px !important; border-radius: 12px !important; }
.access-pill-popover .pill-popover-head {
  display: flex; align-items: center; justify-content: space-between;
  font-size: 13px; font-weight: 600; color: #0f172a;
  padding-bottom: 8px; margin-bottom: 8px; border-bottom: 1px solid #f1f5f9;
}
.access-pill-popover .pill-popover-count { font-size: 12px; font-weight: 500; color: #64748b; }
.access-pill-popover .pill-popover-rows { display: flex; flex-direction: column; gap: 8px; max-height: 240px; overflow-y: auto; }
.access-pill-popover .pill-popover-row { display: flex; align-items: flex-start; gap: 8px; }
</style>
