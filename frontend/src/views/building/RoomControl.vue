<template>
  <div class="page-container room-control">
    <!-- 顶部紧凑 项目/楼宇 切换栏（释放左侧全部宽度给数据表） -->
    <div class="scope-bar" v-loading="treeLoading">
      <div class="scope-bar__group">
        <span class="scope-bar__label">项目</span>
        <el-select
          v-model="currentProject"
          size="small"
          style="width: 220px"
          placeholder="选择项目"
          @change="onProjectSelectChange"
        >
          <el-option v-for="p in treeData" :key="p.projectId" :label="p.label" :value="p.projectId" />
        </el-select>
      </div>
      <div class="scope-bar__divider" />
      <div class="scope-bar__group scope-bar__buildings">
        <span class="scope-bar__label">楼宇</span>
        <button
          type="button"
          class="scope-pill"
          :class="{ active: currentBuilding === null }"
          @click="selectBuilding(null)"
        >
          全部楼宇
        </button>
        <button
          v-for="b in currentProjectBuildings"
          :key="b.buildingId"
          type="button"
          class="scope-pill"
          :class="{ active: currentBuilding === b.buildingId }"
          @click="selectBuilding(b.buildingId)"
        >
          {{ b.label }}
        </button>
      </div>
    </div>

    <!-- 全宽主区 -->
    <div class="main-panel">
      <!-- 顶部精准统计卡（严格按当前项目/楼宇及计租面积口径实时计算） -->
      <div class="stat-cards">
        <div class="stat-card">
          <div class="num" style="color: #1d4ed8">{{ stats.rentedCount ?? 0 }}</div>
          <div class="label">在租房间</div>
        </div>
        <div class="stat-card">
          <div class="num">{{ stats.totalRoom ?? 0 }}</div>
          <div class="label">房源数量</div>
        </div>
        <div class="stat-card">
          <div class="num" style="color: #059669">{{ stats.rentRate ?? 0 }}%</div>
          <div class="label">出租率</div>
        </div>
        <div class="stat-card">
          <div class="num">{{ fmt(stats.manageArea) }}</div>
          <div class="label">计租总面积(㎡)</div>
        </div>
        <div class="stat-card">
          <div class="num" style="color: #0284c7">{{ fmt(stats.rentArea) }}</div>
          <div class="label">在租面积(㎡)</div>
        </div>
      </div>

      <!-- 主卡片：房源清单 & 租客信息并列切换 -->
      <div class="table-card">
        <div class="toolbar">
          <div class="tb-left">
            <el-radio-group v-model="activeView" size="default" @change="onViewChange">
              <el-radio-button value="rooms">房源清单（{{ stats.totalRoom ?? total }}）</el-radio-button>
              <el-radio-button value="tenants">租客信息（{{ tenantCountDisplay }}）</el-radio-button>
            </el-radio-group>
            <span class="scope-chip">{{ currentLabel }}</span>
          </div>

          <div v-if="activeView === 'rooms'" class="tb-right">
            <div class="legend">
              <span v-for="s in statusLegend" :key="s.v"><i :class="'dot dot-' + s.type"></i>{{ s.label }}</span>
            </div>
            <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>新增房间</el-button>
          </div>

          <div v-else class="tb-right">
            <el-input
              v-model="tenantQuery.keyword"
              placeholder="搜索企业全称 / 信用代码 / 联系人 / 房号"
              clearable
              size="small"
              style="width: 240px"
              @keyup.enter="loadTenants"
              @clear="loadTenants"
            />
            <el-select v-model="tenantFilterTab" size="small" style="width: 112px" @change="onTenantFilterChange">
              <el-option label="正常入驻" value="all" />
              <el-option label="企业租客" value="enterprise" />
              <el-option label="个人租客" value="personal" />
              <el-option label="已归档" value="archived" />
            </el-select>
            <el-button size="small" type="success" plain :loading="syncingContracts" @click="syncWithContracts">
              同步正式合同
            </el-button>
            <el-button type="primary" @click="openTenantDialog()"><el-icon><Plus /></el-icon>新增租客</el-button>
          </div>
        </div>

        <!-- ==================== 视图 A：房源清单（仅体现计租面积与关联租客，不体现租金/建筑面积/朝向/装修） ==================== -->
        <template v-if="activeView === 'rooms'">
          <MobileRecordList v-if="isMobile" :items="rooms" :loading="loading" empty-text="暂无房源">
            <template #title="{ row }">
              <span>{{ row.roomNo || row.code }}</span>
              <el-tag :type="statusType(row.status)">{{ statusText(row.status) }}</el-tag>
            </template>
            <template #default="{ row }">
              <div class="mobile-record-summary">
                <span>计租面积：<strong>{{ displayRentArea(row) }} ㎡</strong></span>
              </div>
              <div v-if="tenantsForRoom(row.id).length" class="mobile-record-meta">
                租客：{{ tenantsForRoom(row.id).map(t => t.name).join('、') }}
              </div>
            </template>
            <template #actions="{ row }">
              <el-button link type="primary" @click="showDetail(row)">详情</el-button>
              <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除?" @confirm="remove(row.id)">
                <template #reference><el-button link type="danger">删除</el-button></template>
              </el-popconfirm>
            </template>
          </MobileRecordList>

          <el-table v-else :data="rooms" v-loading="loading" border stripe>
            <el-table-column label="房号 / 分区" width="150">
              <template #default="{ row }">
                <strong>{{ row.roomNo || row.code }}</strong>
                <el-tag v-if="zoneAliasForRoom(row.roomNo)" size="small" type="info" effect="plain" style="margin-left: 6px">
                  {{ zoneAliasForRoom(row.roomNo) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="120" align="center">
              <template #default="{ row }">
                <el-tag :type="statusType(row.status)">{{ statusText(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="计租面积" width="140">
              <template #default="{ row }"><strong>{{ displayRentArea(row) }} ㎡</strong></template>
            </el-table-column>
            <el-table-column label="关联租客" min-width="240">
              <template #default="{ row }">
                <div v-if="tenantsForRoom(row.id).length" class="room-tenants-cell">
                  <el-tag
                    v-for="t in tenantsForRoom(row.id)"
                    :key="t.id"
                    size="small"
                    type="primary"
                    effect="plain"
                    class="clickable-tag"
                    @click="openTenantDialog(t)"
                  >
                    {{ t.name }}
                  </el-tag>
                </div>
                <span v-else class="muted-txt">未关联租客</span>
              </template>
            </el-table-column>
            <el-table-column prop="usageType" label="用途" width="110" />
            <el-table-column label="操作" width="180" fixed="right" align="center">
              <template #default="{ row }">
                <el-button link type="primary" @click="showDetail(row)">详情</el-button>
                <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
                <el-popconfirm title="确认删除?" @confirm="remove(row.id)">
                  <template #reference><el-button link type="danger">删除</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>

          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next"
            :total="total"
            v-model:current-page="query.pageNo"
            v-model:page-size="query.pageSize"
            @change="loadRooms"
          />
        </template>

        <!-- ==================== 视图 B：租客信息（参考园区入驻企业情况表 + 多联系人 + 关联房源 + 营业执照OCR） ==================== -->
        <template v-else>
          <MobileRecordList v-if="isMobile" :items="tenants" :loading="tenantsLoading" empty-text="暂无租客信息">
            <template #title="{ row }">
              <span>{{ row.name }}</span>
              <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '在驻' : '已归档' }}</el-tag>
            </template>
            <template #default="{ row }">
              <div class="mobile-record-summary">
                <span v-if="row.roomNames">房源：<strong>{{ row.roomNames }}</strong></span>
                <span v-if="row.moveInDate">入驻：{{ row.moveInDate }}</span>
              </div>
              <div class="mobile-record-meta">
                {{ formatContactsSummary(row) }}
              </div>
              <div v-if="row.creditCode" class="mobile-record-meta mono-code">{{ row.creditCode }}</div>
              <div v-if="row.regAddress" class="mobile-record-meta">{{ row.regAddress }}</div>
            </template>
            <template #actions="{ row }">
              <el-button v-if="row.licenseFileId" link type="success" @click="previewLicense(row.licenseFileId)">执照</el-button>
              <el-button link type="primary" @click="openTenantDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除该租客?" @confirm="removeTenant(row.id)">
                <template #reference><el-button link type="danger">删除</el-button></template>
              </el-popconfirm>
            </template>
          </MobileRecordList>

          <el-table v-else :data="tenants" v-loading="tenantsLoading" border stripe>
            <el-table-column type="index" label="序号" width="60" align="center" />
            <el-table-column label="企业全称 / 租客名称" min-width="255" show-overflow-tooltip>
              <template #default="{ row }">
                <div class="tenant-name-cell">
                  <strong class="tenant-name-text">{{ row.name }}</strong>
                  <el-tag size="small" :type="row.tenantType === 1 ? 'primary' : 'success'" effect="plain">
                    {{ row.tenantType === 1 ? '企业' : '个人' }}
                  </el-tag>
                </div>
                <div v-if="row.legalPerson" class="sub-line">法人：{{ row.legalPerson }}</div>
              </template>
            </el-table-column>
            <el-table-column label="关联房源" min-width="170">
              <template #default="{ row }">
                <div v-if="roomTagsForTenant(row).length" class="room-tenants-cell">
                  <el-tag v-for="rn in roomTagsForTenant(row)" :key="rn" size="small" type="success" effect="plain">
                    {{ rn }}{{ zoneAliasForRoom(rn) ? `(${zoneAliasForRoom(rn)})` : '' }}
                  </el-tag>
                </div>
                <span v-else class="muted-txt">未关联</span>
              </template>
            </el-table-column>
            <el-table-column label="关联正式合同" min-width="255">
              <template #default="{ row }">
                <div v-if="row.contracts && row.contracts.length" class="room-tenants-cell contract-tags-cell">
                  <el-tag
                    v-for="c in row.contracts"
                    :key="c.id"
                    size="small"
                    :type="c.contractCategory === 'PROPERTY' ? 'success' : 'primary'"
                    effect="plain"
                    class="clickable-tag contract-code-tag"
                    :title="`${c.contractCategory === 'PROPERTY' ? '物业合同' : '租赁合同'} · ${c.code}${c.leaseScope ? ' · ' + c.leaseScope : ''}`"
                    @click="router.push(`/contract/detail/${c.id}`)"
                  >
                    {{ c.contractCategory === 'PROPERTY' ? '物业' : '租赁' }} · {{ c.code }}
                  </el-tag>
                </div>
                <span v-else class="muted-txt">未关联合同</span>
              </template>
            </el-table-column>
            <el-table-column prop="moveInDate" label="入驻时间" width="108" align="center">
              <template #default="{ row }">{{ row.moveInDate || '-' }}</template>
            </el-table-column>
            <el-table-column label="联系人 / 联系电话" min-width="195">
              <template #default="{ row }">
                <div v-for="(c, idx) in parseContacts(row)" :key="idx" class="contact-line">
                  <span class="c-name">{{ c.name || '-' }}</span>
                  <span class="c-phone">{{ c.phone || '' }}</span>
                  <span v-if="c.role" class="c-role">{{ c.role }}</span>
                </div>
                <span v-if="!parseContacts(row).length" class="muted-txt">-</span>
              </template>
            </el-table-column>
            <el-table-column prop="creditCode" label="统一信用代码" width="195" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="mono-code">{{ row.creditCode || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="regAddress" label="注册地址" min-width="210" show-overflow-tooltip>
              <template #default="{ row }">{{ row.regAddress || '-' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="210" fixed="right" align="center">
              <template #default="{ row }">
                <el-button v-if="row.licenseFileId" link type="success" @click="previewLicense(row.licenseFileId)">执照</el-button>
                <el-button link type="primary" @click="openTenantDialog(row)">编辑</el-button>
                <el-popconfirm v-if="row.status === 1" title="确认归档该租客?" @confirm="archiveTenant(row.id)">
                  <template #reference><el-button link type="warning">归档</el-button></template>
                </el-popconfirm>
                <el-popconfirm title="确认删除该租客?" @confirm="removeTenant(row.id)">
                  <template #reference><el-button link type="danger">删除</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>

          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="tenantTotal"
            v-model:current-page="tenantQuery.pageNo"
            v-model:page-size="tenantQuery.pageSize"
            :page-sizes="[10, 20, 50]"
            @change="loadTenants"
          />
        </template>
      </div>
    </div>

    <!-- ==================== 新增 / 编辑房间弹窗（精简为计租面积与基础属性） ==================== -->
    <el-dialog v-model="dialog.visible" :title="dialog.title" :width="isMobile ? '94vw' : '540px'" destroy-on-close>
      <el-form :model="form" label-width="90px" ref="formRef" :rules="rules">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="所属楼宇" prop="buildingId">
              <el-select v-model="form.buildingId" placeholder="请选择" filterable style="width: 100%" @change="onBuildingChange">
                <el-option v-for="b in buildingOptions" :key="b.buildingId" :label="b.label" :value="b.buildingId" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="所属楼层" prop="floorId">
              <el-select
                v-model="form.floorId"
                :placeholder="form.buildingId && !floors.length ? '该楼宇暂无楼层' : '请选择'"
                :disabled="!form.buildingId"
                style="width: 100%"
              >
                <el-option v-for="f in floors" :key="f.id" :label="f.name || `${f.floorNo}层`" :value="f.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-alert v-if="!buildingOptions.length" type="warning" :closable="false" show-icon style="margin: -6px 0 12px">
          <template #title>
            还没有楼宇，房间需要挂在楼宇下。
            <el-button link type="primary" @click="goBuilding">去「建筑管理」新增楼宇</el-button>
          </template>
        </el-alert>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="房号" prop="roomNo"><el-input v-model="form.roomNo" placeholder="如：101 / 601" /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="计租面积(㎡)">
              <el-input-number v-model="form.rentArea" :min="0" :precision="2" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="状态">
              <el-select v-model="form.status" style="width: 100%">
                <el-option v-for="s in allStatus" :key="s.v" :label="s.label" :value="s.v" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="用途"><el-input v-model="form.usageType" placeholder="如：仓配 / 办公" /></el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" @click="submit">确定</el-button>
      </template>
    </el-dialog>

    <!-- ==================== 新增 / 编辑租客弹窗（营业执照拖拽OCR + 多联系人 + 房源关联） ==================== -->
    <el-dialog
      v-model="tenantDlg.visible"
      :title="tenantForm.id ? `编辑租客 · ${tenantForm.name}` : '新增入驻租客'"
      :width="isMobile ? '96vw' : '740px'"
      top="3vh"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <!-- 营业执照拖拽上传 & 自动识别区 -->
      <div
        class="license-dropzone"
        :class="{ dragover: licenseDragOver, loading: licenseRecognizing }"
        @dragover.prevent="licenseDragOver = true"
        @dragleave.prevent="licenseDragOver = false"
        @drop.prevent="onDropLicense"
        v-loading="licenseRecognizing"
        element-loading-text="正在智能识别营业执照信息..."
      >
        <div class="ldz-left">
          <img v-if="licensePreviewUrl" :src="licensePreviewUrl" class="ldz-thumb" alt="营业执照" @click="openLicenseLightbox" />
          <div v-else class="ldz-icon"><el-icon :size="26"><UploadFilled /></el-icon></div>
          <div class="ldz-copy">
            <strong>营业执照拖拽上传 · 自动识别填入</strong>
            <span>支持 JPG / PNG / PDF，上传后自动提取企业全称、信用代码、法人、注册地址与成立日期</span>
          </div>
        </div>
        <div class="ldz-actions">
          <el-upload :show-file-list="false" :http-request="onUploadLicense" accept="image/*,.pdf">
            <el-button size="small" type="primary" plain>选择文件</el-button>
          </el-upload>
          <el-button size="small" type="success" plain @click="triggerLicenseCamera">拍照识别</el-button>
          <input ref="licenseCameraRef" type="file" accept="image/*" capture="environment" style="display: none" @change="onLicenseCameraPicked" />
        </div>
      </div>

      <el-form :model="tenantForm" ref="tenantFormRef" :rules="tenantRules" label-width="110px" size="small" style="margin-top: 14px">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="租客类型" prop="tenantType">
              <el-radio-group v-model="tenantForm.tenantType">
                <el-radio :value="1">企业</el-radio>
                <el-radio :value="2">个人</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="入驻时间">
              <el-input v-model="tenantForm.moveInDate" placeholder="如：2026.5 或 2026-05-01" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item :label="tenantForm.tenantType === 1 ? '企业全称' : '租客姓名'" prop="name">
              <el-input v-model="tenantForm.name" placeholder="请输入企业全称或个人姓名（可上传营业执照自动填入）" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="关联房源">
              <el-select
                v-model="tenantRoomIds"
                multiple
                filterable
                collapse-tags
                collapse-tags-tooltip
                placeholder="选择该租客承租的房源（支持多选）"
                style="width: 100%"
              >
                <el-option
                  v-for="r in allProjectRooms"
                  :key="r.id"
                  :label="`${r.roomNo || r.code}（${displayRentArea(r)} ㎡ · ${statusText(r.status)}）`"
                  :value="r.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="关联租赁合同">
              <el-select
                v-model="tenantLeaseContractIds"
                multiple
                filterable
                collapse-tags
                collapse-tags-tooltip
                placeholder="选择正式租赁合同（可多选）"
                style="width: 100%"
              >
                <el-option
                  v-for="c in formalLeaseContractOptions"
                  :key="c.id"
                  :label="formatFormalContractLabel(c)"
                  :value="c.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="关联物业合同">
              <el-select
                v-model="tenantPropertyContractIds"
                multiple
                filterable
                collapse-tags
                collapse-tags-tooltip
                placeholder="选择正式物业合同（可多选）"
                style="width: 100%"
              >
                <el-option
                  v-for="c in formalPropertyContractOptions"
                  :key="c.id"
                  :label="formatFormalContractLabel(c)"
                  :value="c.id"
                />
              </el-select>
            </el-form-item>
          </el-col>

          <!-- 多联系人动态编辑区 -->
          <el-col :span="24">
            <el-form-item label="联系人及电话">
              <div class="contacts-editor">
                <div v-for="(c, idx) in tenantContacts" :key="idx" class="contact-row">
                  <el-input v-model="c.name" placeholder="联系人姓名" style="width: 130px" />
                  <el-input v-model="c.phone" placeholder="联系电话" style="width: 155px" />
                  <el-input v-model="c.role" placeholder="职务/备注（选填）" style="flex: 1; min-width: 110px" />
                  <el-button
                    v-if="tenantContacts.length > 1"
                    link
                    type="danger"
                    @click="tenantContacts.splice(idx, 1)"
                  >删除</el-button>
                </div>
                <el-button size="small" type="primary" plain @click="addContactRow">+ 添加联系人</el-button>
              </div>
            </el-form-item>
          </el-col>

          <template v-if="tenantForm.tenantType === 1">
            <el-col :span="12">
              <el-form-item label="统一信用代码">
                <el-input v-model="tenantForm.creditCode" placeholder="18位统一社会信用代码" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="法定代表人">
                <el-input v-model="tenantForm.legalPerson" placeholder="法定代表人姓名" />
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="注册地址">
                <el-input v-model="tenantForm.regAddress" placeholder="营业执照住所/注册地址" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="成立日期">
                <el-date-picker v-model="tenantForm.establishDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" style="width: 100%" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="所属行业">
                <el-input v-model="tenantForm.industry" placeholder="如：供应链物流 / 科技研发" />
              </el-form-item>
            </el-col>
          </template>
          <el-col :span="24">
            <el-form-item label="备注">
              <el-input v-model="tenantForm.remark" type="textarea" :rows="2" placeholder="选填" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="tenantDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="tenantDlg.saving" @click="submitTenant">保存租客信息</el-button>
      </template>
    </el-dialog>

    <!-- 营业执照高清预览 -->
    <el-dialog v-model="licenseLightbox.visible" title="营业执照预览" :width="isMobile ? '95vw' : '780px'" append-to-body>
      <img v-if="licenseLightbox.url" :src="licenseLightbox.url" style="width: 100%; border-radius: 8px; display: block" alt="营业执照" />
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus, UploadFilled } from '@element-plus/icons-vue'
import { useProjectStore } from '@/stores/project'
import { useResponsive } from '@/composables/useResponsive'
import MobileRecordList from '@/components/MobileRecordList.vue'
import { projectApi, buildingApi, floorApi, roomApi } from '@/api/building'
import { tenantApi } from '@/api/tenant'
import { fileApi } from '@/api/file'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()
const { isMobile } = useResponsive()

const activeView = ref(route.query.tab === 'tenants' ? 'tenants' : 'rooms')
watch(() => route.query.tab, (tab) => {
  if (tab === 'tenants') activeView.value = 'tenants'
  else if (tab === 'rooms') activeView.value = 'rooms'
})

function showDetail(row) {
  router.push(`/building/room/detail/${row.id}`)
}

// 状态映射
const allStatus = [
  { v: 0, label: '未配置', type: 'info' }, { v: 1, label: '可租', type: 'success' },
  { v: 2, label: '锁定', type: 'warning' }, { v: 3, label: '意向占用', type: 'warning' },
  { v: 4, label: '签约中', type: 'warning' }, { v: 5, label: '在租', type: 'primary' },
  { v: 6, label: '退租处理中', type: 'danger' }, { v: 7, label: '维修', type: 'danger' },
  { v: 8, label: '停用', type: 'danger' }
]
const statusLegend = [allStatus[1], allStatus[5], allStatus[3], allStatus[7]]
const statusMap = Object.fromEntries(allStatus.map(s => [s.v, s]))
const statusText = (v) => statusMap[v]?.label || '-'
const statusType = (v) => statusMap[v]?.type || 'info'
const fmt = (v) => Number(v || 0).toLocaleString('zh-CN', { maximumFractionDigits: 1 })
const displayRentArea = (r) => {
  const v = Number(r?.rentArea || 0) > 0 ? Number(r.rentArea) : Number(r?.buildArea || 0)
  return v.toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}
function zoneAliasForRoom(roomNo) {
  const s = String(roomNo || '').trim()
  if (/^\d+01$/.test(s)) return 'A区'
  if (/^\d+02$/.test(s)) return 'B区'
  if (/^\d+03$/.test(s)) return 'C区'
  return ''
}

// ---- 顶部项目/楼宇切换 ----
const treeLoading = ref(false)
const treeData = ref([])
const currentProject = ref(projectStore.currentProjectId ?? null)
const currentBuilding = ref(null)
const currentLabel = ref('当前园区')
const currentProjectBuildings = computed(() => {
  const proj = treeData.value.find(n => n.projectId === currentProject.value)
  return proj?.children || []
})

async function loadTree() {
  treeLoading.value = true
  try {
    const projects = await projectApi.list()
    const nodes = []
    for (const p of projects || []) {
      const buildings = await buildingApi.list(p.id)
      nodes.push({
        key: 'p-' + p.id, label: p.name, projectId: p.id,
        children: (buildings || []).map(b => ({ key: 'b-' + b.id, label: b.name, projectId: p.id, buildingId: b.id }))
      })
    }
    treeData.value = nodes
    const activePid = currentProject.value ?? projectStore.currentProjectId
    const matched = nodes.find(n => n.projectId === activePid)
    if (matched) {
      currentProject.value = matched.projectId
      currentLabel.value = matched.label
    } else if (nodes.length >= 1) {
      currentProject.value = nodes[0].projectId
      currentLabel.value = nodes[0].label
    }
  } finally { treeLoading.value = false }
}

function reloadScopeData() {
  query.pageNo = 1
  tenantQuery.pageNo = 1
  loadStats()
  loadAllProjectRooms()
  loadAllActiveTenants()
  if (activeView.value === 'rooms') loadRooms()
  else loadTenants()
}

function onProjectSelectChange(pid) {
  currentProject.value = pid ?? null
  currentBuilding.value = null
  const proj = treeData.value.find(n => n.projectId === pid)
  currentLabel.value = proj?.label || '当前园区'
  reloadScopeData()
}

function selectBuilding(buildingId) {
  currentBuilding.value = buildingId ?? null
  const proj = treeData.value.find(n => n.projectId === currentProject.value)
  const bld = currentProjectBuildings.value.find(b => b.buildingId === buildingId)
  currentLabel.value = bld ? `${proj?.label || ''} · ${bld.label}` : (proj?.label || '当前园区')
  reloadScopeData()
}

function onViewChange(view) {
  if (view === 'tenants') loadTenants()
  else loadRooms()
}

// ---- 顶部统计（严格传当前 projectId & buildingId，绝不传 null 覆盖拦截器） ----
const stats = reactive({})
async function loadStats() {
  const params = {}
  const pid = currentProject.value ?? projectStore.currentProjectId
  if (pid != null) params.projectId = pid
  if (currentBuilding.value != null) params.buildingId = currentBuilding.value
  Object.assign(stats, await roomApi.stats(params))
}

// ---- 房源清单 ----
const loading = ref(false)
const rooms = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10 })
const allProjectRooms = ref([])

async function loadRooms() {
  loading.value = true
  try {
    const params = { ...query }
    const pid = currentProject.value ?? projectStore.currentProjectId
    if (pid != null) params.projectId = pid
    if (currentBuilding.value != null) params.buildingId = currentBuilding.value
    const res = await roomApi.page(params)
    rooms.value = res.records || []
    total.value = res.total || 0
  } finally { loading.value = false }
}

async function loadAllProjectRooms() {
  try {
    const params = {}
    const pid = currentProject.value ?? projectStore.currentProjectId
    if (pid != null) params.projectId = pid
    if (currentBuilding.value != null) params.buildingId = currentBuilding.value
    allProjectRooms.value = (await roomApi.list(params)) || []
  } catch { /* ignore */ }
}

// ---- 租客与房源双向映射 ----
const allActiveTenants = ref([])
async function loadAllActiveTenants() {
  try {
    const params = {}
    const pid = currentProject.value ?? projectStore.currentProjectId
    if (pid != null) params.projectId = pid
    allActiveTenants.value = (await tenantApi.list(params)) || []
  } catch { /* ignore */ }
}

function parseRoomIds(tenant) {
  if (!tenant?.roomIdsJson) return []
  try {
    const arr = JSON.parse(tenant.roomIdsJson)
    return Array.isArray(arr) ? arr.map(Number).filter(n => Number.isFinite(n)) : []
  } catch { return [] }
}

const tenantsByRoomId = computed(() => {
  const map = new Map()
  for (const t of allActiveTenants.value) {
    for (const rid of parseRoomIds(t)) {
      if (!map.has(rid)) map.set(rid, [])
      map.get(rid).push(t)
    }
  }
  return map
})

function tenantsForRoom(roomId) {
  return tenantsByRoomId.value.get(Number(roomId)) || []
}

function roomTagsForTenant(row) {
  if (row.roomNames && String(row.roomNames).trim()) {
    return String(row.roomNames).split(/[、,，]/).map(s => s.trim()).filter(Boolean)
  }
  const ids = parseRoomIds(row)
  if (!ids.length) return []
  const byId = new Map(allProjectRooms.value.map(r => [Number(r.id), r.roomNo || r.code || `#${r.id}`]))
  return ids.map(id => byId.get(id) || `#${id}`)
}

// ---- 租客列表 ----
const tenantsLoading = ref(false)
const syncingContracts = ref(false)
const tenants = ref([])
const tenantTotal = ref(0)
const tenantFilterTab = ref('all')
const tenantQuery = reactive({ pageNo: 1, pageSize: 10, keyword: '', tenantType: null, status: 1 })
const tenantCountDisplay = computed(() => tenantTotal.value || allActiveTenants.value.length || 0)

async function syncWithContracts() {
  syncingContracts.value = true
  try {
    const pid = currentProject.value ?? projectStore.currentProjectId
    const res = await tenantApi.syncContracts(pid)
    const parts = [
      `新建租客 ${res?.createdTenants || 0} 家`,
      `更新 ${res?.updatedTenants || 0} 条`,
      `补建物业合同 ${res?.createdPropertyContracts || 0} 份`,
      `关联房源 ${res?.linkedContractRooms || 0} 处`
    ]
    if (res?.fixedLeaseCategory) parts.push(`纠偏租赁分类 ${res.fixedLeaseCategory} 份`)
    ElMessage.success(`同步完成：${parts.join('，')}`)
    await Promise.all([loadStats(), loadRooms(), loadTenants(), loadAllActiveTenants(), loadFormalContracts()])
  } finally {
    syncingContracts.value = false
  }
}

function onTenantFilterChange(val) {
  tenantQuery.pageNo = 1
  tenantQuery.tenantType = null
  tenantQuery.status = 1
  if (val === 'enterprise') tenantQuery.tenantType = 1
  else if (val === 'personal') tenantQuery.tenantType = 2
  else if (val === 'archived') tenantQuery.status = 2
  loadTenants()
}

async function loadTenants() {
  tenantsLoading.value = true
  try {
    const params = { ...tenantQuery }
    const pid = currentProject.value ?? projectStore.currentProjectId
    if (pid != null) params.projectId = pid
    const res = await tenantApi.page(params)
    tenants.value = res.records || []
    tenantTotal.value = res.total || 0
  } finally { tenantsLoading.value = false }
}

function parseContacts(row) {
  const list = []
  if (row?.contactsJson) {
    try {
      const arr = JSON.parse(row.contactsJson)
      if (Array.isArray(arr)) {
        for (const c of arr) {
          if (c && (c.name || c.phone)) list.push({ name: c.name || '', phone: c.phone || '', role: c.role || '' })
        }
      }
    } catch { /* ignore */ }
  }
  if (!list.length && (row?.contact || row?.phone)) {
    list.push({ name: row.contact || '', phone: row.phone || '', role: '' })
  }
  return list
}

function formatContactsSummary(row) {
  const cs = parseContacts(row)
  if (!cs.length) return '未填写联系人'
  return cs.map(c => `${c.name || ''} ${c.phone || ''}`.trim()).join(' / ')
}

// ---- 新增/编辑房间 ----
const formRef = ref()
const dialog = reactive({ visible: false, title: '' })
const blank = { id: null, buildingId: null, floorId: null, roomNo: '', status: 1, usageType: '仓配', rentArea: 0, remark: '' }
const form = reactive({ ...blank })
const rules = {
  buildingId: [{ required: true, message: '请选择所属楼宇', trigger: 'change' }],
  floorId: [{ required: true, message: '请选择所属楼层', trigger: 'change' }],
  roomNo: [{ required: true, message: '请输入房号', trigger: 'blur' }]
}
const buildingOptions = computed(() => treeData.value.flatMap(p =>
  (p.children || []).map(b => ({ buildingId: b.buildingId, label: `${p.label} / ${b.label}` }))))
const floors = ref([])

async function loadFloors(buildingId) {
  floors.value = []
  if (!buildingId) return
  floors.value = await floorApi.ensure(buildingId)
}
function goBuilding() {
  dialog.visible = false
  router.push('/building/building')
}
function onBuildingChange(id) {
  form.floorId = null
  loadFloors(id)
}
function openDialog(row) {
  dialog.visible = true
  dialog.title = row ? '编辑房间' : '新增房间'
  Object.assign(form, blank, row ? row : { buildingId: currentBuilding.value })
  loadFloors(form.buildingId).then(() => {
    if (!row && floors.value.length === 1) form.floorId = floors.value[0].id
  })
  formRef.value?.clearValidate()
}
async function submit() {
  await formRef.value.validate()
  const payload = { ...form, buildArea: form.rentArea }
  form.id ? await roomApi.update(payload) : await roomApi.add(payload)
  ElMessage.success('保存成功')
  dialog.visible = false
  loadRooms()
  loadStats()
  loadAllProjectRooms()
}
async function remove(id) {
  await roomApi.remove(id)
  ElMessage.success('删除成功')
  loadRooms()
  loadStats()
  loadAllProjectRooms()
}

// ---- 新增/编辑租客 + 营业执照拖拽 OCR ----
const tenantFormRef = ref()
const tenantDlg = reactive({ visible: false, saving: false })
const defaultTenantForm = () => ({
  id: null, code: '', name: '', moveInDate: '', tenantType: 1,
  contact: '', phone: '', contactsJson: '[]',
  projectId: currentProject.value ?? projectStore.currentProjectId ?? null,
  roomIdsJson: '[]', roomNames: '',
  industry: '', creditCode: '', licenseFileId: null,
  legalPerson: '', regAddress: '', establishDate: null,
  status: 1, remark: ''
})
const tenantForm = reactive(defaultTenantForm())
const tenantContacts = ref([{ name: '', phone: '', role: '' }])
const tenantRoomIds = ref([])
const allFormalContracts = ref([])
const tenantLeaseContractIds = ref([])
const tenantPropertyContractIds = ref([])

const formalLeaseContractOptions = computed(() =>
  allFormalContracts.value.filter(c => (c.contractCategory || 'LEASE') !== 'PROPERTY')
)
const formalPropertyContractOptions = computed(() =>
  allFormalContracts.value.filter(c => c.contractCategory === 'PROPERTY')
)

function formatFormalContractLabel(c) {
  const parts = [c.code]
  if (c.leaseScope) parts.push(c.leaseScope)
  else if (c.rentArea) parts.push(`${c.rentArea}㎡`)
  if (c.tenantName && Number(c.tenantRefId) !== Number(tenantForm.id)) {
    parts.push(`当前:${c.tenantName}`)
  }
  return parts.join(' · ')
}

async function loadFormalContracts() {
  try {
    const pid = currentProject.value ?? projectStore.currentProjectId
    allFormalContracts.value = (await tenantApi.formalContracts(pid)) || []
  } catch { /* ignore */ }
}
const tenantRules = {
  name: [{ required: true, message: '请输入企业全称或租客名称', trigger: 'blur' }],
  tenantType: [{ required: true, message: '请选择类型', trigger: 'change' }]
}

const licenseDragOver = ref(false)
const licenseRecognizing = ref(false)
const licensePreviewUrl = ref('')
const licenseCameraRef = ref(null)
const licenseLightbox = reactive({ visible: false, url: '' })

function revokePreviewUrl(url) {
  if (url && url.startsWith('blob:')) {
    try { URL.revokeObjectURL(url) } catch {}
  }
}

async function fetchLicenseBlobUrl(fileId) {
  if (!fileId) return ''
  try {
    const res = await fileApi.download(fileId)
    const blob = res?.data instanceof Blob ? res.data : res
    if (blob instanceof Blob && String(blob.type || '').startsWith('image/')) {
      return URL.createObjectURL(blob)
    }
  } catch { /* ignore */ }
  return ''
}

function addContactRow() {
  tenantContacts.value.push({ name: '', phone: '', role: '' })
}

async function openTenantDialog(row) {
  Object.assign(tenantForm, defaultTenantForm())
  revokePreviewUrl(licensePreviewUrl.value)
  licensePreviewUrl.value = ''
  if (row) {
    Object.assign(tenantForm, row)
    const cs = parseContacts(row)
    tenantContacts.value = cs.length ? cs : [{ name: '', phone: '', role: '' }]
    tenantRoomIds.value = parseRoomIds(row)
    const existingContracts = Array.isArray(row.contracts) ? row.contracts : []
    tenantLeaseContractIds.value = existingContracts
      .filter(c => (c.contractCategory || 'LEASE') !== 'PROPERTY')
      .map(c => c.id)
    tenantPropertyContractIds.value = existingContracts
      .filter(c => c.contractCategory === 'PROPERTY')
      .map(c => c.id)
    if (row.licenseFileId) {
      licensePreviewUrl.value = await fetchLicenseBlobUrl(row.licenseFileId)
    }
  } else {
    tenantContacts.value = [{ name: '', phone: '', role: '' }]
    tenantRoomIds.value = []
    tenantLeaseContractIds.value = []
    tenantPropertyContractIds.value = []
  }
  await Promise.all([
    allProjectRooms.value.length ? Promise.resolve() : loadAllProjectRooms(),
    loadFormalContracts()
  ])
  tenantDlg.visible = true
  tenantFormRef.value?.clearValidate()
}

async function recognizeLicenseFile(file) {
  if (!file) return
  licenseRecognizing.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    if (tenantForm.id) fd.append('tenantId', tenantForm.id)
    const res = await tenantApi.ocrLicense(fd)
    if (res?.file?.id) {
      tenantForm.licenseFileId = res.file.id
      revokePreviewUrl(licensePreviewUrl.value)
      licensePreviewUrl.value = await fetchLicenseBlobUrl(res.file.id)
    }
    const f = res?.fields || {}
    const filled = []
    if (f.name) { tenantForm.name = f.name; filled.push('企业全称') }
    if (f.creditCode) { tenantForm.creditCode = f.creditCode; filled.push('信用代码') }
    if (f.legalPerson) { tenantForm.legalPerson = f.legalPerson; filled.push('法人') }
    if (f.regAddress) { tenantForm.regAddress = f.regAddress; filled.push('注册地址') }
    if (f.establishDate) { tenantForm.establishDate = f.establishDate; filled.push('成立日期') }
    if (f.industry && !tenantForm.industry) { tenantForm.industry = f.industry; filled.push('行业') }
    if (filled.length) {
      tenantForm.tenantType = 1
      ElMessage.success(`营业执照已识别并填入：${filled.join('、')}`)
    } else {
      ElMessage.warning(res?.message || '营业执照已上传，请手动核对填写信息')
    }
  } finally {
    licenseRecognizing.value = false
  }
}

async function onUploadLicense(opt) {
  await recognizeLicenseFile(opt.file)
}
async function onDropLicense(e) {
  licenseDragOver.value = false
  const f = e.dataTransfer?.files?.[0]
  if (f) await recognizeLicenseFile(f)
}
function triggerLicenseCamera() {
  licenseCameraRef.value?.click()
}
async function onLicenseCameraPicked(e) {
  const f = e.target?.files?.[0]
  e.target.value = ''
  if (f) await recognizeLicenseFile(f)
}

function openLicenseLightbox() {
  if (!licensePreviewUrl.value) return
  licenseLightbox.url = licensePreviewUrl.value
  licenseLightbox.visible = true
}

async function previewLicense(fileId) {
  const url = await fetchLicenseBlobUrl(fileId)
  if (!url) return ElMessage.info('该营业执照为非图片格式或暂无法预览')
  revokePreviewUrl(licenseLightbox.url)
  licenseLightbox.url = url
  licenseLightbox.visible = true
}

async function submitTenant() {
  await tenantFormRef.value.validate()
  const cleanContacts = tenantContacts.value
    .map(c => ({ name: String(c.name || '').trim(), phone: String(c.phone || '').trim(), role: String(c.role || '').trim() }))
    .filter(c => c.name || c.phone)
  const roomById = new Map(allProjectRooms.value.map(r => [Number(r.id), r.roomNo || r.code || `#${r.id}`]))
  const roomNames = tenantRoomIds.value.map(id => roomById.get(Number(id))).filter(Boolean).join('、')
  const payload = {
    ...tenantForm,
    projectId: tenantForm.projectId ?? currentProject.value ?? projectStore.currentProjectId ?? null,
    contact: cleanContacts[0]?.name || '',
    phone: cleanContacts[0]?.phone || '',
    contactsJson: JSON.stringify(cleanContacts),
    roomIdsJson: JSON.stringify(tenantRoomIds.value),
    roomNames,
    linkedContractIds: [...new Set([...tenantLeaseContractIds.value, ...tenantPropertyContractIds.value])]
  }
  tenantDlg.saving = true
  try {
    if (payload.id) await tenantApi.update(payload)
    else await tenantApi.add(payload)
    ElMessage.success('租客信息已保存')
    tenantDlg.visible = false
    await Promise.all([loadTenants(), loadAllActiveTenants()])
  } finally {
    tenantDlg.saving = false
  }
}

async function archiveTenant(id) {
  await tenantApi.archive(id)
  ElMessage.success('已归档')
  await Promise.all([loadTenants(), loadAllActiveTenants()])
}
async function removeTenant(id) {
  await tenantApi.remove(id)
  ElMessage.success('已删除')
  await Promise.all([loadTenants(), loadAllActiveTenants()])
}

onMounted(async () => {
  await loadTree()
  await Promise.all([loadStats(), loadRooms(), loadAllProjectRooms(), loadAllActiveTenants(), loadTenants()])
})

onBeforeUnmount(() => {
  revokePreviewUrl(licensePreviewUrl.value)
  revokePreviewUrl(licenseLightbox.url)
})
</script>

<style scoped>
.room-control { display: flex; flex-direction: column; gap: 14px; }
.scope-bar {
  display: flex; align-items: center; gap: 14px; flex-wrap: wrap;
  padding: 10px 16px; background: var(--bg-card); border: 1px solid var(--border);
  border-radius: var(--radius); box-shadow: var(--shadow-card);
}
.scope-bar__group { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.scope-bar__label { font-size: 12.5px; font-weight: 600; color: var(--text-secondary); white-space: nowrap; }
.scope-bar__divider { width: 1px; height: 18px; background: var(--border); }
.scope-pill {
  border: 1px solid var(--border); background: #f8fafc; color: var(--text-body);
  border-radius: 999px; padding: 4px 12px; font-size: 12.5px; font-weight: 500;
  cursor: pointer; transition: all .15s ease; line-height: 1.4;
}
.scope-pill:hover { border-color: #93c5fd; color: #1d4ed8; background: #eff6ff; }
.scope-pill.active {
  border-color: #1d4ed8; background: #1d4ed8; color: #ffffff; font-weight: 600;
  box-shadow: 0 2px 6px rgba(29, 78, 216, .22);
}
.main-panel { width: 100%; min-width: 0; }
.toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.tb-left, .tb-right { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.scope-chip {
  font-size: 12px; font-weight: 600; color: #0284c7;
  background: #eff6ff; border: 1px solid rgba(2, 132, 199, .18);
  padding: 4px 10px; border-radius: 999px;
}
.legend { display: flex; gap: 12px; font-size: 12px; color: var(--text-secondary); }
.dot { display: inline-block; width: 8px; height: 8px; border-radius: 50%; margin-right: 4px; }
.dot-success { background: #10b981; } .dot-primary { background: #1d4ed8; }
.dot-warning { background: #f59e0b; } .dot-danger { background: #e11d48; }
.pager { margin-top: 16px; justify-content: flex-end; }

.room-tenants-cell { display: flex; gap: 5px; flex-wrap: wrap; }
.contract-tags-cell { gap: 4px; }
.contract-code-tag { max-width: 240px; overflow: hidden; text-overflow: ellipsis; }
.clickable-tag { cursor: pointer; }
.muted-txt { color: var(--text-muted); font-size: 12px; }
.tenant-name-cell { display: flex; align-items: center; gap: 6px; flex-wrap: nowrap; min-width: 0; }
.tenant-name-text { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sub-line { font-size: 11.5px; color: var(--text-secondary); margin-top: 2px; }
.contact-line { display: flex; align-items: center; gap: 6px; font-size: 12.5px; line-height: 1.65; flex-wrap: wrap; }
.c-name { font-weight: 600; color: var(--text-title); }
.c-phone { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: var(--text-body); }
.c-role { font-size: 11px; color: #0284c7; background: #eff6ff; padding: 0 5px; border-radius: 4px; }
.mono-code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }

/* 营业执照拖拽 OCR 识别区 */
.license-dropzone {
  display: flex; align-items: center; justify-content: space-between; gap: 14px; flex-wrap: wrap;
  padding: 14px 16px; border-radius: 12px;
  border: 1.5px dashed rgba(2, 132, 199, .45);
  background: linear-gradient(135deg, #f0f9ff 0%, #eff6ff 100%);
  transition: all .18s ease;
}
.license-dropzone.dragover {
  border-color: #1d4ed8; background: #dbeafe; transform: scale(1.01);
}
.ldz-left { display: flex; align-items: center; gap: 12px; min-width: 0; flex: 1; }
.ldz-icon {
  width: 48px; height: 48px; border-radius: 10px; flex-shrink: 0;
  display: grid; place-items: center; color: #0284c7; background: #ffffff;
  border: 1px solid rgba(2, 132, 199, .18);
}
.ldz-thumb {
  width: 56px; height: 48px; object-fit: cover; border-radius: 8px;
  border: 1px solid rgba(2, 132, 199, .35); cursor: pointer; flex-shrink: 0;
}
.ldz-copy { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.ldz-copy strong { font-size: 13.5px; color: #0a1629; }
.ldz-copy span { font-size: 12px; color: #475569; }
.ldz-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }

/* 多联系人动态行 */
.contacts-editor { width: 100%; display: flex; flex-direction: column; gap: 8px; }
.contact-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

@media (max-width: 767px), (max-width: 1023px) and (max-height: 500px) {
  .scope-bar { padding: 10px 12px; gap: 10px; }
  .scope-bar__divider { display: none; }
}
</style>
