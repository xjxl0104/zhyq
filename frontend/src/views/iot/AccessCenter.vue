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
        <div class="stat-label">门禁 / 梯控读卡点</div>
        <div class="stat-value">{{ overview.doorTotal }}</div>
        <div class="stat-sub">在线 {{ overview.onlineCount }} · 离线 {{ overview.offlineCount }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">梯控主机（DS-K2210）</div>
        <div class="stat-value is-success">{{ overview.elevatorTotal }}</div>
        <div class="stat-sub">受控楼层通道 {{ overview.floorTotal }} 个</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">已授权控制人员</div>
        <div class="stat-value is-primary">{{ grantStats.active }}</div>
        <div class="stat-sub">已冻结 {{ grantStats.frozen }} · 共计 {{ grantStats.total }} 人</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">海康园区人员库</div>
        <div class="stat-value">{{ overview.personTotal }}</div>
        <div class="stat-sub">人脸 / 门禁卡实名底库</div>
      </div>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <!-- Tab 1: 门禁与梯控权限 -->
      <el-tab-pane label="门禁与梯控权限" name="permissions">
        <div class="filter-bar">
          <el-button type="primary" :disabled="!overview.configured" @click="openGrantDialog()">
            + 配置人员门禁/梯控权限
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
            placeholder="搜索姓名 / 手机 / 企业 / 门禁 / 楼层"
            clearable
            style="width: 240px"
            @keyup.enter="loadGrants()"
            @clear="loadGrants()"
          />
          <el-select v-model="grantQuery.status" style="width: 120px" @change="loadGrants()">
            <el-option label="全部状态" value="ALL" />
            <el-option label="生效中" value="ACTIVE" />
            <el-option label="已冻结" value="FROZEN" />
            <el-option label="已回收" value="REVOKED" />
          </el-select>
          <el-select
            v-model="grantQuery.tenantRefId"
            placeholder="按入驻企业筛选"
            clearable
            filterable
            style="width: 200px"
            @change="loadGrants()"
          >
            <el-option
              v-for="t in tenantPresets"
              :key="t.tenantId"
              :label="t.tenantName"
              :value="t.tenantId"
            />
          </el-select>
          <el-button type="primary" plain :loading="loadingGrants" @click="loadGrants()">查询</el-button>
        </div>

        <div class="table-card">
          <el-table :data="pagedGrantList" v-loading="loadingGrants" border stripe empty-text="暂无门禁梯控授权记录，可点击上方「一键迁入海康存量人员」把现有 1,400+ 人直接迁入台账">
            <el-table-column label="人员" min-width="150">
              <template #default="{ row }">
                <div class="cell-strong">{{ row.personName }}</div>
                <div class="cell-sub" v-if="row.phoneNo || row.orgName">
                  {{ [row.phoneNo, row.orgName].filter(Boolean).join(' · ') }}
                </div>
              </template>
            </el-table-column>
            <el-table-column label="关联入驻企业" min-width="165" show-overflow-tooltip>
              <template #default="{ row }">{{ row.tenantName || '-' }}</template>
            </el-table-column>
            <el-table-column label="已授权大门 / 门禁" min-width="235">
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
            <el-table-column label="已授权电梯 / 楼层" min-width="265">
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
                        <span
                          v-for="fg in row._elev.floorGroups.slice(0, 6)"
                          :key="fg.label"
                          class="access-pill pill-floor"
                        >
                          {{ fg.label }}
                        </span>
                        <span v-if="row._elev.floorGroups.length > 6" class="access-pill pill-more">
                          +{{ row._elev.floorGroups.length - 6 }}
                        </span>
                        <template v-if="row._elev.elevatorCount > 0 && row._elev.elevatorCount <= 2">
                          <span
                            v-for="ev in row._elev.elevators"
                            :key="ev"
                            class="access-pill pill-elevator"
                          >
                            <svg class="pill-icon" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                              <rect x="2.5" y="2" width="11" height="12" rx="2" stroke="currentColor" stroke-width="1.4" />
                              <path d="M6.2 6.8L8 4.8L9.8 6.8M6.2 9.4L8 11.4L9.8 9.4" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
                            </svg>
                            <span>{{ ev }}</span>
                          </span>
                        </template>
                        <span v-else-if="row._elev.elevatorCount > 2" class="access-pill pill-elevator">
                          <svg class="pill-icon" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                            <rect x="2.5" y="2" width="11" height="12" rx="2" stroke="currentColor" stroke-width="1.4" />
                            <path d="M6.2 6.8L8 4.8L9.8 6.8M6.2 9.4L8 11.4L9.8 9.4" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                          <span>{{ row._elev.isAllElevators ? `全梯 · ${row._elev.elevatorCount}台` : `${row._elev.elevatorCount}台电梯` }}</span>
                        </span>
                      </div>
                    </template>
                    <div class="pill-popover-head">
                      <span>已授权电梯与楼层</span>
                      <span class="pill-popover-count">
                        {{ row._elev.floorGroups.length }} 层<template v-if="row._elev.elevatorCount > 0"> · {{ row._elev.elevatorCount }} 台梯</template>
                      </span>
                    </div>
                    <template v-if="row._elev.uniformElevators">
                      <div class="pill-popover-sec">
                        <div class="pill-popover-label">授权楼层</div>
                        <div class="pill-group">
                          <span v-for="fg in row._elev.floorGroups" :key="fg.label" class="access-pill pill-floor">
                            {{ fg.label }}
                          </span>
                        </div>
                      </div>
                      <div class="pill-popover-sec">
                        <div class="pill-popover-label">适用电梯（{{ row._elev.elevatorCount }} 台）</div>
                        <div class="pill-group">
                          <span v-for="ev in row._elev.elevators" :key="ev" class="access-pill pill-elevator">
                            {{ ev }}
                          </span>
                        </div>
                      </div>
                    </template>
                    <div v-else class="pill-popover-rows">
                      <div v-for="fg in row._elev.floorGroups" :key="fg.label" class="pill-popover-row">
                        <span class="access-pill pill-floor">{{ fg.label }}</span>
                        <div class="pill-group">
                          <span v-if="!fg.elevators.length" class="access-pill pill-empty">未标注电梯</span>
                          <span v-for="ev in fg.elevators" :key="ev" class="access-pill pill-elevator">
                            {{ ev }}
                          </span>
                        </div>
                      </div>
                    </div>
                  </el-popover>
                  <div v-else class="pill-group">
                    <span
                      v-for="fg in row._elev.floorGroups"
                      :key="fg.label"
                      class="access-pill pill-floor"
                    >
                      {{ fg.label }}
                    </span>
                  </div>
                </template>
                <span v-else class="access-pill pill-empty">未配置</span>
              </template>
            </el-table-column>
            <el-table-column label="权限有效期" width="180">
              <template #default="{ row }">
                <span class="date-range-text">{{ shortDate(row.startTime) }} ~ {{ shortDate(row.endTime) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="权限状态" width="92" align="center">
              <template #default="{ row }">
                <el-tag :type="grantStatusType(row.status)" size="small" round>{{ grantStatusLabel(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="215" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openGrantDialog(row)">编辑权限</el-button>
                <el-button
                  v-if="row.status === 'ACTIVE'"
                  link
                  type="warning"
                  size="small"
                  @click="handleFreezeOrRevoke(row, false)"
                >
                  冻结停权
                </el-button>
                <el-button
                  v-if="row.status === 'FROZEN'"
                  link
                  type="success"
                  size="small"
                  @click="handleRestore(row)"
                >
                  恢复权限
                </el-button>
                <el-button
                  v-if="row.status === 'ACTIVE' && row.lastSyncStatus !== 'SYNCED'"
                  link
                  type="primary"
                  size="small"
                  @click="handleRetrySync(row)"
                >
                  重试下发
                </el-button>
                <el-button
                  v-if="row.status !== 'REVOKED'"
                  link
                  type="danger"
                  size="small"
                  @click="handleFreezeOrRevoke(row, true)"
                >
                  回收
                </el-button>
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

      <!-- Tab 2: 门禁与梯控点 -->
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
                <span class="status-dot" :class="door.online === 1 ? 'is-online' : 'is-offline'" />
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
              <div>连接状态：{{ door.onlineLabel }}</div>
            </div>
            <div class="door-actions">
              <el-button
                type="primary"
                size="small"
                :loading="controllingCode === door.indexCode"
                :disabled="door.online === 0"
                @click="confirmControl(door, 2, '远程开门')"
              >
                一键开门
              </el-button>
              <el-dropdown trigger="click" @command="(cmd) => onDoorMenuCmd(door, cmd)">
                <el-button size="small" plain :disabled="door.online === 0">更多控制</el-button>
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

      <!-- Tab 3: 梯控主机与楼层 -->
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
                <span class="status-dot" :class="el.online === 1 ? 'is-online' : 'is-offline'" />
                <span class="door-name">{{ el.name }}</span>
              </div>
              <el-tag :type="el.online === 1 ? 'success' : 'info'" size="small" effect="light">
                {{ el.onlineLabel }}
              </el-tag>
            </div>
            <div class="door-meta">
              <div>型号：{{ el.deviceModel || 'DS-K2210' }} <span v-if="el.ip">（{{ el.ip }}）</span></div>
              <div>区域：{{ el.regionPathName || '梯控' }}</div>
              <div>受控楼层（{{ el.floorCount }} 层）：</div>
            </div>
            <div class="floor-tags">
              <span v-for="fl in el.floors" :key="fl.indexCode" class="access-pill pill-floor">
                {{ fl.name }}
              </span>
              <span v-if="!el.floors?.length" class="access-pill pill-empty">暂无楼层通道</span>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 4: 海康人员库 -->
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

      <!-- Tab 5: 实时通行记录 -->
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

      <!-- Tab 6: 本地门禁台账 -->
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

    <!-- 弹窗 1：配置门禁与梯控权限 -->
    <el-dialog
      v-model="grantDialog.visible"
      :title="grantDialog.editingPersonId ? '编辑门禁与梯控权限' : '配置人员门禁与梯控权限'"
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
                <el-button link type="primary" size="small" @click="selectAllDoors(true)">全选</el-button>
                <el-button link size="small" @click="selectAllDoors(false)">清空</el-button>
              </div>
            </div>
            <el-checkbox-group v-model="grantDialog.doorCodes" class="check-grid">
              <el-checkbox v-for="d in doorList" :key="d.indexCode" :value="d.indexCode">
                {{ d.name }}
              </el-checkbox>
            </el-checkbox-group>
            <div v-if="!doorList.length" class="muted">暂无可选门禁点</div>
          </div>
        </el-form-item>

        <el-form-item label="电梯楼层梯控">
          <div class="picker-panel">
            <div class="picker-panel__head">
              <span>已选 <strong>{{ grantDialog.floorCodes.length }}</strong> / {{ allFloorItems.length }} 个电梯楼层通道</span>
              <div class="picker-panel__btns">
                <el-button link type="primary" size="small" @click="selectAllFloors(true)">全选全部</el-button>
                <el-button link size="small" @click="selectAllFloors(false)">清空</el-button>
              </div>
            </div>

            <!-- 按楼层一键跨全部电梯勾选 -->
            <div v-if="availableFloorNos.length" class="quick-floor-bar">
              <span class="quick-floor-label">按楼层快选（全部电梯）：</span>
              <el-button
                v-for="fno in availableFloorNos"
                :key="fno"
                size="small"
                round
                :type="isFloorNoFullySelected(fno) ? 'primary' : 'default'"
                :plain="!isFloorNoFullySelected(fno)"
                @click="toggleFloorNoAcrossElevators(fno)"
              >
                {{ fno }}F
              </el-button>
            </div>

            <!-- 按电梯控制器明细微调 -->
            <div v-if="elevatorList.length" class="elevator-picker-list">
              <div v-for="el in elevatorList" :key="el.indexCode" class="elevator-picker-row">
                <div class="elevator-picker-name">
                  <span>{{ el.name }}</span>
                  <el-button link type="primary" size="small" @click="toggleSingleElevator(el)">
                    {{ isElevatorFullySelected(el) ? '取消本梯' : '全选本梯' }}
                  </el-button>
                </div>
                <el-checkbox-group v-model="grantDialog.floorCodes" class="elevator-floor-checks">
                  <el-checkbox v-for="fl in el.floors" :key="fl.indexCode" :value="fl.indexCode">
                    {{ fl.name }}
                  </el-checkbox>
                </el-checkbox-group>
              </div>
            </div>
            <div v-else class="muted">暂无可选电梯楼层通道</div>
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
          <el-input v-model="grantDialog.remark" placeholder="如：新入职开通、租户续签延期（选填）" />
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
          <el-select
            v-model="createPersonDialog.orgIndexCode"
            filterable
            placeholder="选择海康组织机构"
            style="width: 100%"
            :loading="loadingOrgs"
          >
            <el-option
              v-for="o in orgList"
              :key="o.orgIndexCode"
              :label="o.orgPathName || o.orgName"
              :value="o.orgIndexCode"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="性别">
          <el-radio-group v-model="createPersonDialog.gender">
            <el-radio value="1">男</el-radio>
            <el-radio value="2">女</el-radio>
            <el-radio value="0">未知</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="createPersonDialog.phoneNo" placeholder="选填" />
        </el-form-item>
        <el-form-item label="工号">
          <el-input v-model="createPersonDialog.jobNo" placeholder="选填" />
        </el-form-item>
        <el-form-item label="身份证号">
          <el-input v-model="createPersonDialog.certificateNo" placeholder="选填" />
        </el-form-item>
        <el-form-item label="门禁卡号">
          <el-input v-model="createPersonDialog.cardNo" placeholder="留空自动分配虚拟梯控卡（9995xxxxxx），支持刷脸乘梯" />
        </el-form-item>
        <el-form-item label="人脸照片">
          <div class="face-upload-box">
            <input type="file" accept="image/jpeg,image/png" @change="(e) => onPickFaceFile(e, 'create')" />
            <img v-if="createPersonDialog.facePreview" :src="createPersonDialog.facePreview" class="face-thumb" alt="人脸预览" />
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createPersonDialog.visible = false">取消</el-button>
        <el-button :loading="createPersonDialog.saving" @click="submitCreatePerson(false)">仅建档</el-button>
        <el-button type="primary" :loading="createPersonDialog.saving" @click="submitCreatePerson(true)">建档并立即配楼层</el-button>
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

    <!-- 弹窗 6：权限操作审计日志 -->
    <el-dialog v-model="logDialog.visible" title="门禁与梯控权限操作审计日志" width="880px">
      <el-table :data="logDialog.list" v-loading="logDialog.loading" border stripe max-height="460">
        <el-table-column label="时间" width="165">
          <template #default="{ row }">{{ formatIsoTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column prop="personName" label="人员" width="105" />
        <el-table-column label="操作类型" width="100" align="center">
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

    <!-- 抓拍图弹窗 -->
    <el-dialog v-model="picDialog.visible" :title="picDialog.title" width="440px" @closed="revokePicUrl">
      <div v-loading="picDialog.loading" class="pic-box">
        <img v-if="picDialog.url" :src="picDialog.url" alt="抓拍图" class="pic-img" />
        <div v-else-if="picDialog.error" class="pic-error">{{ picDialog.error }}</div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { accessApi, deviceApi } from '@/api/iot'

const activeTab = ref('permissions')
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

// 门禁与梯控授权台账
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
const grantQuery = reactive({ keyword: '', status: 'ALL', tenantRefId: undefined })

const grantStats = computed(() => {
  const list = grantList.value || []
  let active = 0
  let frozen = 0
  for (const g of list) {
    if (g.status === 'ACTIVE') active++
    else if (g.status === 'FROZEN') frozen++
  }
  return { total: list.length, active, frozen }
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

// 人员库
const loadingPersons = ref(false)
const personList = ref([])
const personTotal = ref(0)
const personQuery = reactive({ personName: '', phoneNo: '', pageNo: 1, pageSize: 20 })

// 人员选择器与组织列表
const loadingPersonPicker = ref(false)
const personPickerOptions = ref([])
const loadingOrgs = ref(false)
const orgList = ref([])

// 本地台账
const loadingLedger = ref(false)
const ledgerList = ref([])
const ledgerTotal = ref(0)
const ledgerQuery = reactive({ pageNo: 1, pageSize: 20 })

// 抓拍图弹窗
const picDialog = reactive({ visible: false, title: '通行抓拍', loading: false, url: '', error: '' })

// 授权配置弹窗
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

// 企业批量冻结/恢复弹窗
const tenantActionDialog = reactive({
  visible: false,
  saving: false,
  tenantRefId: undefined,
  mode: 'freeze',
  reason: ''
})

// 新建海康人员弹窗
const createPersonDialog = reactive({
  visible: false,
  saving: false,
  personName: '',
  orgIndexCode: '',
  gender: '1',
  phoneNo: '',
  jobNo: '',
  certificateNo: '',
  cardNo: '',
  faceDataBase64: '',
  facePreview: ''
})

// 上传人脸弹窗
const faceDialog = reactive({
  visible: false,
  saving: false,
  personId: '',
  personName: '',
  faceDataBase64: '',
  facePreview: ''
})

// 门禁卡管理弹窗
const cardDialog = reactive({
  visible: false,
  loading: false,
  binding: false,
  personId: '',
  personName: '',
  orgIndexCode: '',
  newCardNo: '',
  cards: []
})

// 审计日志弹窗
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
  for (const it of rawItems) {
    shortCounts.set(it.shortName, (shortCounts.get(it.shortName) || 0) + 1)
  }

  return rawItems.map((it) => {
    const label = shortCounts.get(it.shortName) > 1
      ? it.rawName.replace(/_门_(\d+)$/, ' #$1')
      : it.shortName
    const isOffice = /物业|办公|机房|财务|管理处/.test(it.rawName)
    return {
      key: it.key,
      label,
      rawName: it.rawName,
      variant: isOffice ? 'office' : 'gate'
    }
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
    if (!floorMap.has(label)) {
      floorMap.set(label, { label, floorNo: fno, sortKey, elevators: new Set() })
    }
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
    .map((g) => ({
      label: g.label,
      floorNo: g.floorNo,
      elevators: Array.from(g.elevators).sort(naturalCompare)
    }))

  const elevators = Array.from(allElevators).sort(naturalCompare)
  const totalParkElevators = elevatorList.value.length
  const isAllElevators = totalParkElevators > 0 && elevators.length >= totalParkElevators

  let uniformElevators = floorGroups.length > 0 && elevators.length > 0
  if (uniformElevators) {
    const firstKey = floorGroups[0].elevators.join('|')
    uniformElevators = floorGroups.every((g) => g.elevators.join('|') === firstKey)
  }

  return {
    floorGroups,
    elevators,
    elevatorCount: elevators.length,
    isAllElevators,
    uniformElevators
  }
}

function pad(n) {
  return String(n).padStart(2, '0')
}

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

function shortDate(raw) {
  if (!raw) return '-'
  return String(raw).slice(0, 10)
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
  if (st === 'FROZEN') return 'warning'
  return 'info'
}

function grantStatusLabel(st) {
  return { ACTIVE: '生效中', FROZEN: '已冻结', REVOKED: '已回收' }[st] || st || '-'
}

function syncStatusType(st) {
  if (st === 'SYNCED' || st === 'SUCCESS') return 'success'
  if (st === 'CONFIGURED') return 'primary'
  if (st === 'PENDING_HIK_PERM') return 'warning'
  if (st === 'FAILED') return 'danger'
  return 'info'
}

function syncStatusLabel(st) {
  return {
    SYNCED: '已下发设备',
    SUCCESS: '成功',
    CONFIGURED: '已写平台',
    PENDING_HIK_PERM: '待开海康写权限',
    FAILED: '下发失败'
  }[st] || st || '-'
}

function logActionTag(action) {
  if (action === 'GRANT' || action === 'RESTORE' || action === 'PERSON_ADD') return 'success'
  if (action === 'FREEZE') return 'warning'
  if (action === 'REVOKE' || action === 'CARD_UNBIND') return 'danger'
  return 'primary'
}

function logActionLabel(action) {
  return {
    GRANT: '新增授权',
    UPDATE: '变更权限',
    FREEZE: '冻结停权',
    RESTORE: '恢复权限',
    REVOKE: '回收权限',
    PERSON_ADD: '新建人员',
    FACE_UPLOAD: '上传人脸',
    CARD_BIND: '绑定门禁卡',
    CARD_UNBIND: '退卡解绑'
  }[action] || action || '-'
}

async function runCapabilityProbe() {
  probingCapabilities.value = true
  try {
    const res = await accessApi.capabilities()
    capabilityPanel.checks = res?.checks || []
    capabilityPanel.visible = true
    if (res?.allReadReady) {
      ElMessage.success('海康 OpenAPI 基础与权限接口已连通')
    } else {
      ElMessage.warning('部分海康接口需核查权限，请将鼠标悬停在黄色标签查看说明')
    }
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

async function loadGrants() {
  loadingGrants.value = true
  try {
    const res = await accessApi.grants({
      keyword: grantQuery.keyword || undefined,
      status: grantQuery.status || undefined,
      tenantRefId: grantQuery.tenantRefId || undefined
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
      '将一次性从海康平台拉取全部存量人员档案、人脸状态、虚拟梯控卡有效期，并按组织路径（如二楼/六楼/7楼/物业）与入驻企业房源自动识别楼层写入本平台台账。该操作仅落库建台账，不会改动现场电梯/门禁硬件。是否立即开始？',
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
    await loadGrants()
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
  if (!overview.configured) {
    doorList.value = []
    return
  }
  loadingDoors.value = true
  try {
    const res = await accessApi.doors({ keyword: doorKeyword.value || undefined, pageNo: 1, pageSize: 200 })
    doorList.value = res?.list || []
  } finally {
    loadingDoors.value = false
  }
}

async function loadElevators() {
  if (!overview.configured) {
    elevatorList.value = []
    elevatorFloorTotal.value = 0
    return
  }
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
    const res = await accessApi.persons({
      personName: query || undefined,
      pageNo: 1,
      pageSize: 100
    })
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

function setQuickDuration(years) {
  const start = new Date()
  start.setHours(0, 0, 0, 0)
  const end = new Date(start)
  end.setFullYear(end.getFullYear() + years)
  end.setHours(23, 59, 59, 0)
  grantDialog.timeRange = [formatLocalDateTime(start), formatLocalDateTime(end)]
}

async function ensureGrantResourcesLoaded() {
  const tasks = []
  if (!doorList.value.length && overview.configured) tasks.push(loadDoors())
  if (!elevatorList.value.length && overview.configured) tasks.push(loadElevators())
  if (!tenantPresets.value.length) tasks.push(loadTenantPresets())
  if (!personPickerOptions.value.length && overview.configured) tasks.push(searchPersonPicker(''))
  if (tasks.length) await Promise.all(tasks)
}

async function openGrantDialog(existingGrant = null) {
  await ensureGrantResourcesLoaded()
  if (existingGrant) {
    mergePersonPickerOptions([existingGrant])
    grantDialog.editingPersonId = existingGrant.personId
    grantDialog.personIds = [existingGrant.personId]
    grantDialog.tenantRefId = existingGrant.tenantRefId || undefined
    grantDialog.doorCodes = (existingGrant.doors || []).map((d) => d.indexCode)
    grantDialog.floorCodes = (existingGrant.floors || []).map((f) => f.indexCode)
    grantDialog.timeRange = existingGrant.startTime && existingGrant.endTime
      ? [existingGrant.startTime, existingGrant.endTime]
      : []
    if (!grantDialog.timeRange.length) setQuickDuration(1)
    grantDialog.remark = existingGrant.remark || ''
    grantDialog.pushImmediately = true
  } else {
    grantDialog.editingPersonId = ''
    grantDialog.personIds = []
    grantDialog.tenantRefId = undefined
    grantDialog.doorCodes = []
    grantDialog.floorCodes = []
    setQuickDuration(1)
    grantDialog.remark = ''
    grantDialog.pushImmediately = true
  }
  grantDialog.visible = true
}

async function openGrantForPerson(personRow) {
  mergePersonPickerOptions([personRow])
  const existing = (grantList.value || []).find((g) => g.personId === personRow.personId)
  if (existing) {
    await openGrantDialog(existing)
    return
  }
  await openGrantDialog(null)
  grantDialog.personIds = [personRow.personId]
}

function onSelectTenantPreset(tenantId) {
  if (!tenantId) return
  const preset = (tenantPresets.value || []).find((t) => t.tenantId === tenantId)
  if (preset && !grantDialog.floorCodes.length) {
    applyTenantPreset(preset)
  }
}

function applyTenantPreset(preset) {
  if (!preset) return
  const targetFloors = new Set((preset.recommendedFloors || []).map((n) => Number(n)))
  const matchedCodes = allFloorItems.value
    .filter((fl) => targetFloors.has(extractFloorNumber(fl)))
    .map((fl) => fl.indexCode)
  grantDialog.floorCodes = Array.from(new Set(matchedCodes))
  if (preset.contractEndDate) {
    const start = new Date()
    start.setHours(0, 0, 0, 0)
    grantDialog.timeRange = [formatLocalDateTime(start), `${preset.contractEndDate} 23:59:59`]
  }
  ElMessage.success(`已套用「${preset.tenantName}」推荐楼层（${matchedCodes.length} 个电梯通道）`)
}

function selectAllDoors(selectAll) {
  grantDialog.doorCodes = selectAll ? doorList.value.map((d) => d.indexCode) : []
}

function selectAllFloors(selectAll) {
  grantDialog.floorCodes = selectAll ? allFloorItems.value.map((f) => f.indexCode) : []
}

function isFloorNoFullySelected(fno) {
  const matching = allFloorItems.value.filter((fl) => extractFloorNumber(fl) === fno)
  if (!matching.length) return false
  const selectedSet = new Set(grantDialog.floorCodes)
  return matching.every((fl) => selectedSet.has(fl.indexCode))
}

function toggleFloorNoAcrossElevators(fno) {
  const matchingCodes = allFloorItems.value
    .filter((fl) => extractFloorNumber(fl) === fno)
    .map((fl) => fl.indexCode)
  const selectedSet = new Set(grantDialog.floorCodes)
  const fullySelected = matchingCodes.every((c) => selectedSet.has(c))
  if (fullySelected) {
    matchingCodes.forEach((c) => selectedSet.delete(c))
  } else {
    matchingCodes.forEach((c) => selectedSet.add(c))
  }
  grantDialog.floorCodes = Array.from(selectedSet)
}

function isElevatorFullySelected(el) {
  const codes = (el.floors || []).map((f) => f.indexCode)
  if (!codes.length) return false
  const selectedSet = new Set(grantDialog.floorCodes)
  return codes.every((c) => selectedSet.has(c))
}

function toggleSingleElevator(el) {
  const codes = (el.floors || []).map((f) => f.indexCode)
  const selectedSet = new Set(grantDialog.floorCodes)
  const fully = codes.every((c) => selectedSet.has(c))
  if (fully) codes.forEach((c) => selectedSet.delete(c))
  else codes.forEach((c) => selectedSet.add(c))
  grantDialog.floorCodes = Array.from(selectedSet)
}

async function submitGrant() {
  if (!grantDialog.personIds.length) {
    ElMessage.warning('请至少选择一名授权人员')
    return
  }
  if (!grantDialog.doorCodes.length && !grantDialog.floorCodes.length) {
    ElMessage.warning('请至少勾选一个门禁点或电梯楼层')
    return
  }
  if (!Array.isArray(grantDialog.timeRange) || grantDialog.timeRange.length < 2) {
    ElMessage.warning('请选择权限有效期')
    return
  }

  const personMap = new Map(personPickerOptions.value.map((p) => [p.personId, p]))
  const persons = grantDialog.personIds.map((pid) => {
    const p = personMap.get(pid)
    return {
      personId: pid,
      personName: p?.personName || pid,
      phoneNo: p?.phoneNo || '',
      orgIndexCode: p?.orgIndexCode || '',
      orgName: p?.orgName || ''
    }
  })

  const doorSet = new Set(grantDialog.doorCodes)
  const doors = doorList.value
    .filter((d) => doorSet.has(d.indexCode))
    .map((d) => ({
      indexCode: d.indexCode,
      name: d.name,
      channelNo: d.channelNo || '1',
      parentIndexCode: d.parentIndexCode || ''
    }))

  const floorSet = new Set(grantDialog.floorCodes)
  const floors = allFloorItems.value
    .filter((f) => floorSet.has(f.indexCode))
    .map((f) => ({
      indexCode: f.indexCode,
      name: f.name,
      channelNo: f.channelNo || '1',
      floorNo: extractFloorNumber(f),
      parentIndexCode: f.parentIndexCode || '',
      elevatorName: f.elevatorName || ''
    }))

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
    if (res?.syncStatus === 'SYNCED') {
      ElMessage.success(res?.message || '权限已保存并触发设备下发')
    } else {
      ElMessage.warning(res?.message || '权限配置已保存，请关注海康同步状态')
    }
    grantDialog.visible = false
    await loadGrants()
  } finally {
    grantDialog.saving = false
  }
}

async function handleFreezeOrRevoke(row, permanentRevoke) {
  const title = permanentRevoke ? '彻底回收权限确认' : '冻结停权确认'
  const tip = permanentRevoke
    ? `确认彻底回收「${row.personName}」的全部门禁与电梯权限？回收后将清空配置并立即下发设备生效。`
    : `确认冻结「${row.personName}」的门禁与电梯权限？冻结后将从设备移除通行权，原配置保留可随时一键恢复。`
  let reason = ''
  try {
    const promptRes = await ElMessageBox.prompt(tip, title, {
      confirmButtonText: permanentRevoke ? '确认回收' : '确认冻结',
      cancelButtonText: '取消',
      inputPlaceholder: '选填原因（如：退租离场 / 欠费暂停）',
      type: 'warning'
    })
    reason = promptRes?.value || ''
  } catch {
    return
  }
  const res = await accessApi.freezeOrRevoke({
    personId: row.personId,
    permanentRevoke,
    reason
  })
  if (res?.syncStatus === 'SYNCED') ElMessage.success(res?.message || '操作已完成')
  else ElMessage.warning(res?.message || '状态已更新，请关注海康同步状态')
  await loadGrants()
}

async function handleRestore(row) {
  try {
    await ElMessageBox.confirm(
      `确认恢复「${row.personName}」已冻结的门禁与电梯权限并立即下发至硬件设备？`,
      '恢复权限确认',
      { confirmButtonText: '确认恢复', cancelButtonText: '取消', type: 'info' }
    )
  } catch {
    return
  }
  const res = await accessApi.restoreGrant(row.personId)
  if (res?.syncStatus === 'SYNCED') ElMessage.success(res?.message || '权限已恢复并下发')
  else ElMessage.warning(res?.message || '已触发恢复，请关注海康同步状态')
  await loadGrants()
}

async function handleRetrySync(row) {
  const res = await accessApi.restoreGrant(row.personId)
  if (res?.syncStatus === 'SYNCED') ElMessage.success(res?.message || '已重试下发至海康设备')
  else ElMessage.warning(res?.message || '重试完成，请查看海康同步提示')
  await loadGrants()
}

function openTenantActionDialog() {
  if (!tenantPresets.value.length) loadTenantPresets()
  tenantActionDialog.tenantRefId = undefined
  tenantActionDialog.mode = 'freeze'
  tenantActionDialog.reason = ''
  tenantActionDialog.visible = true
}

async function submitTenantAction() {
  if (!tenantActionDialog.tenantRefId) {
    ElMessage.warning('请选择入驻企业')
    return
  }
  tenantActionDialog.saving = true
  try {
    const payload = { tenantRefId: tenantActionDialog.tenantRefId, reason: tenantActionDialog.reason }
    const res = tenantActionDialog.mode === 'freeze'
      ? await accessApi.freezeTenant(payload)
      : await accessApi.restoreTenant(payload)
    ElMessage.success(res?.message || '批量操作已执行')
    tenantActionDialog.visible = false
    await loadGrants()
  } finally {
    tenantActionDialog.saving = false
  }
}

// 人员建档、人脸压缩上传、门禁卡管理
async function openCreatePersonDialog() {
  if (!orgList.value.length) await loadOrgs()
  Object.assign(createPersonDialog, {
    visible: true,
    saving: false,
    personName: '',
    orgIndexCode: orgList.value[0]?.orgIndexCode || '',
    gender: '1',
    phoneNo: '',
    jobNo: '',
    certificateNo: '',
    cardNo: '',
    faceDataBase64: '',
    facePreview: ''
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
    } else {
      faceDialog.faceDataBase64 = compressed
      faceDialog.facePreview = compressed
    }
  } catch (e) {
    ElMessage.error(e?.message || '处理人脸图片失败')
  }
}

async function submitCreatePerson(openGrantNext = false) {
  if (!createPersonDialog.personName.trim()) {
    ElMessage.warning('请输入人员姓名')
    return
  }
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
    const notes = [res?.faceNote, res?.cardNote].filter(Boolean).join('，')
    ElMessage.success(`建档成功：${res?.personName || createPersonDialog.personName}${notes ? `（${notes}）` : ''}`)
    createPersonDialog.visible = false
    await Promise.all([loadPersons(), searchPersonPicker('')])
    if (openGrantNext && res?.personId) {
      const orgObj = orgList.value.find((o) => o.orgIndexCode === createPersonDialog.orgIndexCode)
      await openGrantForPerson({
        personId: res.personId,
        personName: res.personName || createPersonDialog.personName.trim(),
        phoneNo: createPersonDialog.phoneNo.trim(),
        orgIndexCode: createPersonDialog.orgIndexCode,
        orgName: orgObj?.orgPathName || orgObj?.orgName || ''
      })
    }
  } finally {
    createPersonDialog.saving = false
  }
}

function openFaceDialog(personRow) {
  Object.assign(faceDialog, {
    visible: true,
    saving: false,
    personId: personRow.personId,
    personName: personRow.personName,
    faceDataBase64: '',
    facePreview: ''
  })
}

async function submitUploadFace() {
  if (!faceDialog.faceDataBase64) {
    ElMessage.warning('请先选择人脸照片')
    return
  }
  faceDialog.saving = true
  try {
    const res = await accessApi.uploadFace({
      personId: faceDialog.personId,
      personName: faceDialog.personName,
      faceDataBase64: faceDialog.faceDataBase64
    })
    ElMessage.success(res?.message || '人脸照片已上传至海康平台')
    faceDialog.visible = false
    await loadPersons()
  } finally {
    faceDialog.saving = false
  }
}

async function openCardDialog(personRow) {
  Object.assign(cardDialog, {
    visible: true,
    loading: true,
    binding: false,
    personId: personRow.personId,
    personName: personRow.personName,
    orgIndexCode: personRow.orgIndexCode || '',
    newCardNo: '',
    cards: []
  })
  try {
    const res = await accessApi.personCards(personRow.personId)
    cardDialog.cards = Array.isArray(res) ? res : []
  } finally {
    cardDialog.loading = false
  }
}

async function submitBindCard() {
  if (!cardDialog.newCardNo.trim()) {
    ElMessage.warning('请输入门禁卡号')
    return
  }
  cardDialog.binding = true
  try {
    const res = await accessApi.bindCard({
      personId: cardDialog.personId,
      personName: cardDialog.personName,
      orgIndexCode: cardDialog.orgIndexCode,
      cardNo: cardDialog.newCardNo.trim()
    })
    ElMessage.success(res?.message || '门禁卡绑定成功')
    cardDialog.newCardNo = ''
    cardDialog.cards = await accessApi.personCards(cardDialog.personId)
  } finally {
    cardDialog.binding = false
  }
}

async function submitUnbindCard(cardRow) {
  try {
    await ElMessageBox.confirm(`确认对卡号「${cardRow.cardNo}」执行退卡解绑？`, '退卡确认', {
      confirmButtonText: '确认解绑',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  const res = await accessApi.unbindCard({
    personId: cardDialog.personId,
    personName: cardDialog.personName,
    cardNo: cardRow.cardNo
  })
  ElMessage.success(res?.message || '门禁卡已解绑')
  cardDialog.cards = await accessApi.personCards(cardDialog.personId)
}

async function openLogDialog() {
  logDialog.visible = true
  await loadLogs()
}

async function loadLogs() {
  logDialog.loading = true
  try {
    const res = await accessApi.grantLogs({ limit: 80 })
    logDialog.list = Array.isArray(res) ? res : []
  } finally {
    logDialog.loading = false
  }
}

// 远程开门与通行记录、人员库、本地台账
async function confirmControl(door, controlType, actionLabel) {
  try {
    await ElMessageBox.confirm(
      `确认对「${door.name}」执行【${actionLabel}】操作？该操作会实时下发至现场门禁设备并记录审计日志。`,
      '远程门禁控制确认',
      { confirmButtonText: '确认执行', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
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
  if (!overview.configured) {
    eventList.value = []
    eventTotal.value = 0
    return
  }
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

function searchEvents() {
  eventQuery.pageNo = 1
  loadEvents()
}

function resetEvents() {
  const n = new Date()
  Object.assign(eventQuery, {
    doorIndexCode: '',
    personName: '',
    timeRange: [new Date(n.getTime() - 7 * 24 * 60 * 60 * 1000), n],
    pageNo: 1
  })
  loadEvents()
}

function revokePicUrl() {
  if (picDialog.url) {
    URL.revokeObjectURL(picDialog.url)
    picDialog.url = ''
  }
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
      let msg = '抓拍图片暂不可访问（园区图片服务端口可能未映射至公网）'
      try {
        const parsed = JSON.parse(await blob.text())
        if (parsed?.message) msg = parsed.message
      } catch { /* ignore */ }
      picDialog.error = msg
    } else {
      picDialog.url = URL.createObjectURL(blob)
    }
  } catch (e) {
    picDialog.error = e?.message || '抓拍图片加载失败（园区图片服务端口可能未映射至公网）'
  } finally {
    picDialog.loading = false
  }
}

async function loadPersons() {
  if (!overview.configured) {
    personList.value = []
    personTotal.value = 0
    return
  }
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

function searchPersons() {
  personQuery.pageNo = 1
  loadPersons()
}

function resetPersons() {
  Object.assign(personQuery, { personName: '', phoneNo: '', pageNo: 1 })
  loadPersons()
}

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
  if (name === 'permissions') loadGrants()
  if (name === 'doors' && !doorList.value.length && overview.configured) loadDoors()
  if (name === 'elevators' && !elevatorList.value.length && overview.configured) loadElevators()
  if (name === 'events' && !eventList.value.length && overview.configured) loadEvents()
  if (name === 'persons' && !personList.value.length && overview.configured) loadPersons()
  if (name === 'ledger') loadLedger()
}

async function reloadAll() {
  await Promise.all([loadOverview(), loadGrants(), loadTenantPresets()])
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
.stat-value.is-danger { color: #dc2626; }
.stat-value.is-primary { color: #2563eb; }
.stat-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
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
.cell-strong {
  font-weight: 600;
  color: var(--el-text-color-primary, #0f172a);
}
.cell-sub {
  font-size: 12px;
  color: #64748b;
  margin-top: 2px;
}
.date-range-text {
  font-size: 12.5px;
  color: #475569;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.preset-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}
.date-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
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
  max-height: 220px;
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
.floor-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-top: 8px;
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
.status-dot.is-offline { background: #94a3b8; }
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

@media (max-width: 768px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .check-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

<style>
/* 授权大门 / 电梯楼层胶囊标签（同时作用于表格与 teleport 的 el-popover） */
.access-center .pill-group,
.access-pill-popover .pill-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
}

.access-center .pill-group.is-interactive {
  cursor: pointer;
}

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
  transition: background-color 0.15s ease, border-color 0.15s ease, transform 0.15s ease;
}

.access-center .pill-dot,
.access-pill-popover .pill-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex-shrink: 0;
}

.access-center .pill-icon,
.access-pill-popover .pill-icon {
  width: 12px;
  height: 12px;
  flex-shrink: 0;
}

.access-center .pill-label,
.access-pill-popover .pill-label {
  max-width: 132px;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 大门 / 普通门禁：科技钴蓝胶囊 */
.access-center .pill-door,
.access-pill-popover .pill-door {
  background: #eff6ff;
  border-color: #bfdbfe;
  color: #1d4ed8;
}
.access-center .pill-door .pill-dot,
.access-pill-popover .pill-door .pill-dot {
  background: #2563eb;
}

/* 物业 / 办公类门禁：靛紫胶囊 */
.access-center .pill-office,
.access-pill-popover .pill-office {
  background: #eef2ff;
  border-color: #c7d2fe;
  color: #4338ca;
}
.access-center .pill-office .pill-dot,
.access-pill-popover .pill-office .pill-dot {
  background: #6366f1;
}

/* 楼层胶囊：翡翠绿，等宽数字 */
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

/* 电梯范围胶囊：量子青 */
.access-center .pill-elevator,
.access-pill-popover .pill-elevator {
  background: #f0fdfa;
  border-color: #99f6e4;
  color: #0f766e;
  font-variant-numeric: tabular-nums;
}

/* 超出折叠 +N 胶囊 */
.access-center .pill-more,
.access-pill-popover .pill-more {
  background: #f1f5f9;
  border-color: #cbd5e1;
  color: #475569;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.access-center .pill-group.is-interactive:hover .pill-more {
  background: #e2e8f0;
  border-color: #94a3b8;
  color: #0f172a;
}

/* 空状态胶囊 */
.access-center .pill-empty,
.access-pill-popover .pill-empty {
  background: #f8fafc;
  border: 1px dashed #cbd5e1;
  color: #94a3b8;
  font-weight: 400;
}

/* Popover 详情布局 */
.access-pill-popover {
  padding: 12px 14px !important;
  border-radius: 12px !important;
}

.access-pill-popover .pill-popover-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  padding-bottom: 8px;
  margin-bottom: 8px;
  border-bottom: 1px solid #f1f5f9;
}

.access-pill-popover .pill-popover-count {
  font-size: 12px;
  font-weight: 500;
  color: #64748b;
  font-variant-numeric: tabular-nums;
}

.access-pill-popover .pill-popover-sec + .pill-popover-sec {
  margin-top: 10px;
}

.access-pill-popover .pill-popover-label {
  font-size: 11.5px;
  font-weight: 600;
  color: #64748b;
  margin-bottom: 6px;
}

.access-pill-popover .pill-popover-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 240px;
  overflow-y: auto;
}

.access-pill-popover .pill-popover-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
</style>
