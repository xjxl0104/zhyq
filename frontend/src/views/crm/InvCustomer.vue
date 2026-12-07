<template>
  <div class="page-container">
    <!-- 顶部双业务线切换按钮：租仓客户 / 电商客户 -->
    <div class="biz-switch-bar">
      <div class="biz-buttons">
        <el-button
          :type="bizType === 'WAREHOUSE_LEASE' ? 'primary' : 'default'"
          size="large"
          @click="switchBiz('WAREHOUSE_LEASE')"
        >
          租仓客户（{{ stats.leaseCount ?? 0 }}）
        </el-button>
        <el-button
          :type="bizType === 'ECOMMERCE' ? 'warning' : 'default'"
          size="large"
          @click="switchBiz('ECOMMERCE')"
        >
          电商客户 / 云仓发货（{{ stats.ecommerceCount ?? 0 }}）
        </el-button>
      </div>
      <div class="biz-tip">
        招商闭环：<strong>渠道管理（获取客户） → 客户管理（日常维护与跟进） → 线索管理（需求明晰后立项重点跟进）</strong>；点「明确线索」即可为客户立项重点跟进商机
      </div>
    </div>

    <!-- 统计卡片 -->
    <div class="stat-row">
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">{{ isEcom ? '电商客户总数' : '租仓客户总数' }}</div>
        <div class="stat-value">{{ stats.total ?? 0 }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">渠道引荐客户</div>
        <div class="stat-value">{{ stats.channelBrought ?? 0 }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">已拜访</div>
        <div class="stat-value">{{ stats.visited ?? 0 }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">已签约合作</div>
        <div class="stat-value">{{ stats.signed ?? 0 }}</div>
      </el-card>
      <el-card class="stat-card" shadow="never">
        <div class="stat-label">当月新增</div>
        <div class="stat-value">{{ stats.monthNew ?? 0 }}</div>
      </el-card>
    </div>

    <!-- 筛选区 -->
    <details class="search-bar" :open="!isMobile">
      <summary class="search-bar__summary">查询与筛选</summary>
      <el-form :inline="true" :model="query">
        <el-form-item label="关键词">
          <el-input v-model="query.keyword" placeholder="公司/店铺/品牌/联系人/电话" clearable style="width: 210px" />
        </el-form-item>
        <el-form-item label="渠道类型">
          <el-select v-model="query.channelCategory" placeholder="全部" clearable style="width: 110px">
            <el-option v-for="c in CHANNEL_CATEGORY_OPTIONS" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="关联渠道">
          <el-select v-model="query.channelId" placeholder="全部渠道" clearable filterable style="width: 165px">
            <el-option v-for="ch in channels" :key="ch.id" :label="`${ch.name}（${ch.channelCategory || '中介'}）`" :value="ch.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="拜访状态">
          <el-select v-model="query.visited" placeholder="全部" clearable style="width: 105px">
            <el-option label="已拜访" :value="1" />
            <el-option label="未拜访" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item label="客户等级">
          <el-select v-model="query.grade" placeholder="全部" clearable style="width: 145px">
            <el-option v-for="g in GRADE_OPTIONS" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="query.ownerName" placeholder="对接人" clearable style="width: 110px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </details>

    <!-- 列表区 -->
    <div class="table-card">
      <div class="toolbar">
        <span class="section-title">{{ isEcom ? '电商 / 云仓发货客户台账' : '租仓客户台账' }}</span>
        <el-button type="primary" @click="openDialog()">
          <el-icon><Plus /></el-icon>{{ isEcom ? '新增电商客户' : '新增租仓客户' }}
        </el-button>
      </div>

      <MobileRecordList v-if="isMobile" :items="list" :loading="loading" :empty-text="isEcom ? '暂无电商客户' : '暂无租仓客户'">
        <template #title="{ row }">
          <span class="m-title-main">{{ row.name }}</span>
          <el-tag :type="row.status === 2 ? 'success' : (row.status === 3 ? 'danger' : 'primary')" size="small">
            {{ row.status === 2 ? '已签约' : (row.status === 3 ? '已暂缓' : '跟进中') }}
          </el-tag>
        </template>
        <template #default="{ row }">
          <div class="mobile-record-summary">
            <strong>{{ row.customerNo || '未编号' }}</strong>
            <el-tag v-if="row.grade" :type="gradeType(row.grade)" size="small">{{ row.grade.charAt(0) }}级</el-tag>
            <el-tag :type="row.visited === 1 ? 'success' : 'warning'" size="small" effect="plain">
              {{ row.visited === 1 ? '已拜访' : '未拜访' }}
            </el-tag>
            <el-tag v-if="row.lng && row.lat" type="primary" size="small" effect="plain">已定位</el-tag>
          </div>
          <div class="mobile-record-meta">
            联系人：{{ row.contact || '—' }}<span v-if="row.contactPosition">({{ row.contactPosition }})</span>
            <template v-if="row.phone">
              · <a :href="`tel:${row.phone}`" class="tel-link">{{ row.phone }}</a>
            </template>
          </div>
          <div class="mobile-record-meta">
            来源：
            <template v-if="row.channelId">
              <el-tag size="small" :type="channelCategoryType(row.channelCategory)" effect="plain" style="margin-right: 4px">{{ row.channelCategory || '中介' }}</el-tag>
              {{ row.channelName || `#${row.channelId}` }}
            </template>
            <span v-else>{{ row.source || '自主开发' }}</span>
          </div>
          <div v-if="!isEcom" class="mobile-record-meta">
            需求：{{ [row.demandArea ? `面积 ${row.demandArea}` : '', row.coopMode, row.budgetPrice].filter(Boolean).join(' · ') || '—' }}
          </div>
          <div v-else class="mobile-record-meta">
            电商：{{ [row.salesPlatforms, row.productCategories, row.dailyOrders ? `日单 ${row.dailyOrders}` : '', row.warehouseMode].filter(Boolean).join(' · ') || '—' }}
          </div>
          <div v-if="row.address || row.region" class="mobile-record-meta">
            地址：{{ row.address || row.region }} · 负责人 {{ row.ownerName || '—' }}
          </div>
          <div class="mobile-record-meta">
            跟进 {{ row.followCount ?? 0 }} 次{{ row.lastFollowDate ? `（最近 ${row.lastFollowDate}）` : '' }}
            <el-tag
              v-if="row.activeLeadCount > 0"
              type="warning"
              size="small"
              effect="plain"
              style="margin-left: 6px; cursor: pointer"
              @click="goCustomerLeads(row)"
            >
              重点线索 {{ row.activeLeadCount }} 条
            </el-tag>
          </div>
        </template>
        <template #actions="{ row }">
          <el-button link type="warning" @click="openClarifyLead(row)">明确线索</el-button>
          <el-button link type="primary" @click="openFollow(row)">跟进记录</el-button>
          <el-button link :type="row.visited === 1 ? 'info' : 'success'" @click="toggleVisited(row)">
            {{ row.visited === 1 ? '改为未拜访' : '标记已拜访' }}
          </el-button>
          <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
          <el-popconfirm title="确认删除该客户？" @confirm="remove(row.id)">
            <template #reference><el-button link type="danger">删除</el-button></template>
          </el-popconfirm>
        </template>
      </MobileRecordList>

      <el-table v-else :data="list" v-loading="loading" border stripe>
        <el-table-column prop="customerNo" label="编号" width="98" fixed />
        <el-table-column prop="name" label="客户/公司/店铺名称" min-width="180" fixed show-overflow-tooltip>
          <template #default="{ row }">
            <strong>{{ row.name }}</strong>
            <div v-if="row.brandName" class="sub-txt">品牌：{{ row.brandName }}</div>
          </template>
        </el-table-column>
        <el-table-column label="联系人" width="130" show-overflow-tooltip>
          <template #default="{ row }">
            {{ row.contact || '—' }}
            <span v-if="row.contactPosition" class="sub-inline">({{ row.contactPosition }})</span>
          </template>
        </el-table-column>
        <el-table-column prop="phone" label="联系电话" width="128" />
        <el-table-column label="来源渠道" min-width="155" show-overflow-tooltip>
          <template #default="{ row }">
            <template v-if="row.channelId">
              <el-tag size="small" :type="channelCategoryType(row.channelCategory)" effect="plain" style="margin-right: 4px">
                {{ row.channelCategory || '中介' }}
              </el-tag>
              <span>{{ row.channelName || `#${row.channelId}` }}</span>
            </template>
            <span v-else class="muted">{{ row.source || '自主开发' }}</span>
          </template>
        </el-table-column>

        <!-- 租仓客户专属列 -->
        <template v-if="!isEcom">
          <el-table-column prop="demandArea" label="需求面积(㎡)" width="115" />
          <el-table-column prop="coopMode" label="合作方式" width="125" show-overflow-tooltip />
          <el-table-column prop="budgetPrice" label="心理价位" width="115" show-overflow-tooltip />
          <el-table-column prop="intentPark" label="意向园区" min-width="135" show-overflow-tooltip />
        </template>

        <!-- 电商/云仓发货客户专属列 -->
        <template v-else>
          <el-table-column prop="salesPlatforms" label="销售平台" min-width="130" show-overflow-tooltip />
          <el-table-column prop="productCategories" label="销售品类" min-width="130" show-overflow-tooltip />
          <el-table-column prop="dailyOrders" label="日均单量" width="115" />
          <el-table-column prop="skuCount" label="SKU数" width="95" />
          <el-table-column prop="warehouseMode" label="现有仓配" width="100" />
          <el-table-column prop="painPoints" label="核心痛点" min-width="140" show-overflow-tooltip />
        </template>

        <el-table-column label="定位/拜访" width="135" align="center">
          <template #default="{ row }">
            <el-tag
              :type="row.visited === 1 ? 'success' : 'warning'"
              size="small"
              effect="plain"
              style="cursor: pointer"
              title="点击切换拜访状态"
              @click="toggleVisited(row)"
            >
              {{ row.visited === 1 ? '已拜访' : '未拜访' }}
            </el-tag>
            <el-tag v-if="row.lng && row.lat" type="primary" size="small" effect="plain" style="margin-left: 4px">已定位</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="等级" width="80" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.grade" :type="gradeType(row.grade)" size="small">{{ row.grade.charAt(0) }}</el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column prop="ownerName" label="负责人" width="90" />
        <el-table-column label="跟进 / 重点线索" width="155">
          <template #default="{ row }">
            <div class="follow-cell">
              <span>跟进 {{ row.followCount ?? 0 }} 次</span>
              <span v-if="row.lastFollowDate" class="sub-txt">{{ row.lastFollowDate }}</span>
              <el-tag
                v-if="row.activeLeadCount > 0"
                type="warning"
                size="small"
                effect="plain"
                style="cursor: pointer; margin-top: 2px"
                @click="goCustomerLeads(row)"
              >
                已立项 {{ row.activeLeadCount }} 条线索 →
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 2 ? 'success' : (row.status === 3 ? 'danger' : 'primary')" size="small">
              {{ row.status === 2 ? '已签约' : (row.status === 3 ? '已暂缓' : '跟进中') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button link type="warning" @click="openClarifyLead(row)">明确线索</el-button>
            <el-button link type="primary" @click="openFollow(row)">跟进</el-button>
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-popconfirm title="确认删除该客户？" @confirm="remove(row.id)">
              <template #reference><el-button link type="danger">删除</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        background
        layout="total, prev, pager, next, sizes"
        :total="total"
        v-model:current-page="query.pageNo"
        v-model:page-size="query.pageSize"
        :page-sizes="[10, 20, 50]"
        @change="load"
      />
    </div>

    <!-- 新增/编辑客户弹窗 -->
    <el-dialog
      v-model="dialog.visible"
      :title="form.id ? `编辑${isEcom ? '电商' : '租仓'}客户` : `新增${isEcom ? '电商' : '租仓'}客户`"
      width="860px"
      top="4vh"
      destroy-on-close
    >
      <el-form :model="form" label-width="115px" size="small">
        <el-divider content-position="left">基础档案与渠道归属</el-divider>
        <el-row :gutter="14">
          <el-col :span="12">
            <el-form-item :label="isEcom ? '公司/店铺名称' : '客户/公司名称'" required>
              <el-input v-model="form.name" placeholder="请输入客户全称或店铺名" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="品牌名称">
              <el-input v-model="form.brandName" placeholder="选填，品牌名" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="联系人"><el-input v-model="form.contact" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="对接人职位"><el-input v-model="form.contactPosition" placeholder="如：运营总监/老板" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="联系电话"><el-input v-model="form.phone" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="微信号"><el-input v-model="form.wechat" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="行业/主营"><el-input v-model="form.industry" placeholder="如：美妆/服装/食品/物流" /></el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="客户来源">
              <el-select v-model="form.source" clearable allow-create filterable style="width: 100%">
                <el-option v-for="s in SOURCE_OPTIONS" :key="s" :label="s" :value="s" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="16">
            <el-form-item label="关联渠道人员">
              <el-select v-model="form.channelId" clearable filterable placeholder="若是中介/同行/伙伴带来，请在此关联渠道人员" style="width: 100%">
                <el-option
                  v-for="ch in channels"
                  :key="ch.id"
                  :label="`[${ch.channelCategory || '中介'}] ${ch.name}${ch.contact ? ' · ' + ch.contact : ''}${ch.phone ? ' (' + ch.phone + ')' : ''}`"
                  :value="ch.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="对接负责人"><el-input v-model="form.ownerName" placeholder="招商人员" /></el-form-item>
          </el-col>
        </el-row>

        <!-- 租仓客户专属区块 -->
        <template v-if="!isEcom">
          <el-divider content-position="left">租仓需求信息</el-divider>
          <el-row :gutter="14">
            <el-col :span="8"><el-form-item label="需求面积(㎡)"><el-input v-model="form.demandArea" placeholder="如：3000㎡" /></el-form-item></el-col>
            <el-col :span="8">
              <el-form-item label="意向合作方式">
                <el-select v-model="form.coopMode" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="m in COOP_MODE_OPTIONS" :key="m" :label="m" :value="m" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8"><el-form-item label="心理价位"><el-input v-model="form.budgetPrice" placeholder="如：28元/㎡·月" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item label="意向租期"><el-input v-model="form.coopPeriod" placeholder="如：3年" /></el-form-item></el-col>
            <el-col :span="12"><el-form-item label="意向园区/区域"><el-input v-model="form.intentPark" placeholder="如：白云/花都/DIPARK" /></el-form-item></el-col>
          </el-row>
        </template>

        <!-- 电商/云仓发货客户专属区块（参考云仓业务核心维度，完全独立存储） -->
        <template v-else>
          <el-divider content-position="left">电商发货与仓配需求信息</el-divider>
          <el-row :gutter="14">
            <el-col :span="24">
              <el-form-item label="销售平台">
                <el-checkbox-group v-model="ecomDraft.salesPlatforms">
                  <el-checkbox v-for="v in ECOM_PLATFORM_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="销售品类">
                <el-checkbox-group v-model="ecomDraft.productCategories">
                  <el-checkbox v-for="v in ECOM_CATEGORY_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="产品重量段">
                <el-checkbox-group v-model="ecomDraft.productWeights">
                  <el-checkbox v-for="v in ECOM_WEIGHT_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="SKU 数量">
                <el-select v-model="form.skuCount" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_SKU_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="日均单量">
                <el-select v-model="form.dailyOrders" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_DAILY_ORDER_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="平均包裹件数">
                <el-select v-model="form.itemsPerParcel" clearable allow-create filterable style="width: 100%">
                  <el-option v-for="v in ECOM_ITEMS_PER_PARCEL_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="指定快递承运商">
                <el-checkbox-group v-model="ecomDraft.couriers">
                  <el-checkbox v-for="v in ECOM_COURIER_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="目前仓配方式">
                <el-select v-model="form.warehouseMode" clearable style="width: 100%">
                  <el-option v-for="v in ECOM_WAREHOUSE_MODE_OPTIONS" :key="v" :label="v" :value="v" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="16">
              <el-form-item label="目前合作快递">
                <el-checkbox-group v-model="ecomDraft.currentCouriers">
                  <el-checkbox v-for="v in ECOM_COURIER_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item label="最头疼的问题">
                <el-checkbox-group v-model="ecomDraft.painPoints">
                  <el-checkbox v-for="v in ECOM_PAIN_POINT_OPTIONS" :key="v" :value="v" :label="v" />
                </el-checkbox-group>
              </el-form-item>
            </el-col>
          </el-row>
        </template>

        <el-divider content-position="left">地理定位与拜访状态</el-divider>
        <el-row :gutter="14">
          <el-col :span="12"><el-form-item label="所在地区"><el-input v-model="form.region" placeholder="如：广州市白云区" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="详细地址"><el-input v-model="form.address" placeholder="客户公司/仓库地址" /></el-form-item></el-col>
          <el-col :span="24">
            <el-form-item label="地图定位">
              <AmapLocationPicker
                v-model:lng="form.lng"
                v-model:lat="form.lat"
                v-model:address="form.address"
                v-model:region="form.region"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="是否已拜访">
              <el-radio-group v-model="form.visited">
                <el-radio :value="1">已拜访</el-radio>
                <el-radio :value="0">未拜访</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="客户等级">
              <el-select v-model="form.grade" clearable style="width: 100%">
                <el-option v-for="g in GRADE_OPTIONS" :key="g" :label="g" :value="g" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="状态">
              <el-select v-model="form.status" style="width: 100%">
                <el-option label="跟进中" :value="1" />
                <el-option label="已签约" :value="2" />
                <el-option label="已暂缓/流失" :value="3" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" :rows="2" /></el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="submit">保存客户</el-button>
      </template>
    </el-dialog>

    <!-- 明确线索（从客户立项为重点需求线索）弹窗 -->
    <el-dialog
      v-model="clarifyDlg.visible"
      title="明确客户需求 · 立项为重点线索"
      width="640px"
      destroy-on-close
      append-to-body
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
        :title="`客户「${clarifyDlg.customer?.name || ''}」的需求已明晰？立项后将在线索管理中生成一条关联该客户的重点线索，方便推进看仓、报价与签约。`"
      />
      <el-form :model="clarifyDlg.form" label-width="110px" size="small">
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="线索业务线" required>
              <el-radio-group v-model="clarifyDlg.form.leadCategory">
                <el-radio-button value="LEASE">租仓线索</el-radio-button>
                <el-radio-button value="SHIPPING">发货线索</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="初始商机阶段">
              <el-select v-model="clarifyDlg.form.status" style="width: 100%">
                <el-option v-for="s in STATUS_OPTIONS" :key="s.value" :label="`${s.shortLabel} (${s.percent}%)`" :value="s.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col v-if="clarifyDlg.form.leadCategory === 'LEASE'" :span="12">
            <el-form-item label="明确需求面积">
              <el-input v-model="clarifyDlg.form.demandArea" placeholder="如：3500㎡" />
            </el-form-item>
          </el-col>
          <el-col v-else :span="12">
            <el-form-item label="日均单量">
              <el-input v-model="clarifyDlg.form.orderVolume" placeholder="如：3000-5000单" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="心理价位/预算">
              <el-input v-model="clarifyDlg.form.budgetPrice" placeholder="如：22元/㎡·月" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="意向合作方式">
              <el-select v-model="clarifyDlg.form.coopMode" clearable allow-create filterable style="width: 100%">
                <el-option v-for="m in COOP_MODE_OPTIONS" :key="m" :label="m" :value="m" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="线索等级">
              <el-select v-model="clarifyDlg.form.grade" clearable style="width: 100%">
                <el-option v-for="g in GRADE_OPTIONS" :key="g" :label="g" :value="g" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="跟进负责人">
              <el-input v-model="clarifyDlg.form.ownerName" placeholder="负责推进成交的同事" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="下次跟进计划">
              <el-date-picker
                v-model="clarifyDlg.form.nextFollow"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="选择计划时间"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="明确需求说明">
              <el-input
                v-model="clarifyDlg.form.remark"
                type="textarea"
                :rows="3"
                placeholder="记录本次客户明晰下来的具体需求、入驻时间节点、关键决策点等"
              />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="clarifyDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="clarifyDlg.saving" @click="submitClarifyLead(false)">立项并留在本页</el-button>
        <el-button type="warning" :loading="clarifyDlg.saving" @click="submitClarifyLead(true)">立项并去线索管理跟进</el-button>
      </template>
    </el-dialog>

    <LeadFollowDrawer v-model="followVisible" :customer="followCustomer" @saved="load" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import { channelApi, invCustomerApi } from '@/api/crm'
import { CHANNEL_CATEGORY_OPTIONS, channelCategoryType } from './agencyOptions'
import {
  COOP_MODE_OPTIONS, ECOM_CATEGORY_OPTIONS, ECOM_COURIER_OPTIONS, ECOM_DAILY_ORDER_OPTIONS,
  ECOM_ITEMS_PER_PARCEL_OPTIONS, ECOM_PAIN_POINT_OPTIONS, ECOM_PLATFORM_OPTIONS,
  ECOM_SKU_OPTIONS, ECOM_WAREHOUSE_MODE_OPTIONS, ECOM_WEIGHT_OPTIONS,
  GRADE_OPTIONS, SOURCE_OPTIONS, STATUS_OPTIONS, gradeType
} from './leadOptions'
import AmapLocationPicker from './AmapLocationPicker.vue'
import LeadFollowDrawer from './LeadFollowDrawer.vue'
import MobileRecordList from '@/components/MobileRecordList.vue'
import { useResponsive } from '@/composables/useResponsive'

const route = useRoute()
const router = useRouter()
const { isMobile } = useResponsive()
const bizType = ref('WAREHOUSE_LEASE')
const isEcom = computed(() => bizType.value === 'ECOMMERCE')

const loading = ref(false)
const list = ref([])
const total = ref(0)
const channels = ref([])
const stats = reactive({ total: 0, leaseCount: 0, ecommerceCount: 0, channelBrought: 0, visited: 0, signed: 0, monthNew: 0 })

const query = reactive({
  pageNo: 1, pageSize: 10, keyword: '', channelId: null, channelCategory: '', visited: null, grade: '', ownerName: ''
})

async function loadChannels() {
  try { channels.value = await channelApi.list() || [] } catch { channels.value = [] }
}

async function load() {
  loading.value = true
  try {
    const [pageRes, statsRes] = await Promise.all([
      invCustomerApi.page({ ...query, bizType: bizType.value }),
      invCustomerApi.stats({ bizType: bizType.value })
    ])
    list.value = pageRes?.records || []
    total.value = pageRes?.total || 0
    Object.assign(stats, statsRes || {})
  } finally {
    loading.value = false
  }
}

function switchBiz(next) {
  if (bizType.value === next) return
  bizType.value = next
  query.pageNo = 1
  load()
}

function search() { query.pageNo = 1; load() }
function reset() {
  Object.assign(query, { pageNo: 1, keyword: '', channelId: null, channelCategory: '', visited: null, grade: '', ownerName: '' })
  load()
}

const dialog = reactive({ visible: false, saving: false })
const form = reactive({})
const ecomDraft = reactive({
  salesPlatforms: [], productCategories: [], productWeights: [], couriers: [], currentCouriers: [], painPoints: []
})

const splitCsv = (s) => (s ? String(s).split(/[、,，]/).map((x) => x.trim()).filter(Boolean) : [])
const joinCsv = (arr) => (Array.isArray(arr) && arr.length ? arr.join('、') : '')

function openDialog(row = null) {
  Object.keys(form).forEach((k) => delete form[k])
  Object.assign(form, {
    id: row?.id || null,
    bizType: row?.bizType || bizType.value,
    name: row?.name || '',
    brandName: row?.brandName || '',
    contact: row?.contact || '',
    contactPosition: row?.contactPosition || '',
    phone: row?.phone || '',
    wechat: row?.wechat || '',
    industry: row?.industry || '',
    source: row?.source || '',
    channelId: row?.channelId || null,
    demandArea: row?.demandArea || '',
    coopMode: row?.coopMode || '',
    budgetPrice: row?.budgetPrice || '',
    coopPeriod: row?.coopPeriod || '',
    intentPark: row?.intentPark || '',
    skuCount: row?.skuCount || '',
    dailyOrders: row?.dailyOrders || '',
    itemsPerParcel: row?.itemsPerParcel || '',
    warehouseMode: row?.warehouseMode || '',
    region: row?.region || '',
    address: row?.address || '',
    lng: row?.lng ?? null,
    lat: row?.lat ?? null,
    visited: row?.visited ?? 0,
    grade: row?.grade || '',
    ownerName: row?.ownerName || '',
    status: row?.status ?? 1,
    remark: row?.remark || ''
  })
  ecomDraft.salesPlatforms = splitCsv(row?.salesPlatforms)
  ecomDraft.productCategories = splitCsv(row?.productCategories)
  ecomDraft.productWeights = splitCsv(row?.productWeights)
  ecomDraft.couriers = splitCsv(row?.couriers)
  ecomDraft.currentCouriers = splitCsv(row?.currentCouriers)
  ecomDraft.painPoints = splitCsv(row?.painPoints)
  dialog.visible = true
}

async function submit() {
  if (!form.name?.trim()) return ElMessage.warning('请输入客户/公司/店铺名称')
  dialog.saving = true
  try {
    const payload = {
      ...form,
      bizType: bizType.value,
      salesPlatforms: joinCsv(ecomDraft.salesPlatforms),
      productCategories: joinCsv(ecomDraft.productCategories),
      productWeights: joinCsv(ecomDraft.productWeights),
      couriers: joinCsv(ecomDraft.couriers),
      currentCouriers: joinCsv(ecomDraft.currentCouriers),
      painPoints: joinCsv(ecomDraft.painPoints)
    }
    if (form.id) await invCustomerApi.update(payload)
    else await invCustomerApi.add(payload)
    ElMessage.success(form.id ? '客户已更新' : '客户已新增')
    dialog.visible = false
    await load()
  } finally {
    dialog.saving = false
  }
}

async function toggleVisited(row) {
  const next = row.visited === 1 ? 0 : 1
  await invCustomerApi.markVisited(row.id, next)
  row.visited = next
  ElMessage.success(next === 1 ? '已标记为已拜访' : '已改为未拜访')
  const statsRes = await invCustomerApi.stats({ bizType: bizType.value })
  Object.assign(stats, statsRes || {})
}

async function remove(id) {
  await invCustomerApi.remove(id)
  ElMessage.success('已删除')
  await load()
}

// 客户日常跟进抽屉
const followVisible = ref(false)
const followCustomer = ref(null)
function openFollow(row) {
  followCustomer.value = row
  followVisible.value = true
}

// 明确需求 -> 立项为重点线索
const clarifyDlg = reactive({
  visible: false,
  saving: false,
  customer: null,
  form: {}
})

function openClarifyLead(row) {
  clarifyDlg.customer = row
  clarifyDlg.form = {
    leadCategory: row.bizType === 'ECOMMERCE' ? 'SHIPPING' : 'LEASE',
    status: 2, // 默认进入「跟进中/需求确认」
    demandArea: row.demandArea || '',
    orderVolume: row.dailyOrders || '',
    budgetPrice: row.budgetPrice || '',
    coopMode: row.coopMode || '',
    coopPeriod: row.coopPeriod || '',
    intentPark: row.intentPark || '',
    grade: row.grade || 'A级（高意向/急需）',
    ownerName: row.ownerName || '',
    nextFollow: row.nextFollow || '',
    remark: row.remark || ''
  }
  clarifyDlg.visible = true
}

async function submitClarifyLead(goLeadPage = false) {
  if (!clarifyDlg.customer?.id) return
  clarifyDlg.saving = true
  try {
    const res = await invCustomerApi.createLead(clarifyDlg.customer.id, clarifyDlg.form)
    ElMessage.success(`已为「${clarifyDlg.customer.name}」立项重点线索 ${res?.leadNo || ''}`)
    clarifyDlg.visible = false
    if (goLeadPage) {
      router.push({
        path: '/crm/lead',
        query: { invCustomerId: String(clarifyDlg.customer.id), leadCategory: res?.leadCategory || clarifyDlg.form.leadCategory }
      })
    } else {
      await load()
    }
  } finally {
    clarifyDlg.saving = false
  }
}

function goCustomerLeads(row) {
  router.push({
    path: '/crm/lead',
    query: { invCustomerId: String(row.id), leadCategory: row.bizType === 'ECOMMERCE' ? 'SHIPPING' : 'LEASE' }
  })
}

onMounted(async () => {
  await loadChannels()
  await load()
  if (route.query.channelId && route.query.action === 'add') {
    const cid = Number(route.query.channelId)
    openDialog(null)
    if (Number.isFinite(cid) && cid > 0) {
      form.channelId = cid
      form.source = '渠道引荐'
    }
  }
})
</script>

<style scoped>
.follow-cell { display: flex; flex-direction: column; align-items: flex-start; gap: 2px; font-size: 12px; }
.biz-switch-bar {
  display: flex; align-items: center; justify-content: space-between;
  flex-wrap: wrap; gap: 10px; margin-bottom: 14px;
  padding: 12px 16px; background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color-lighter); border-radius: 10px;
}
.biz-buttons { display: flex; gap: 10px; flex-wrap: wrap; }
.biz-tip { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.5; }
.stat-row { display: grid; grid-template-columns: repeat(5, 1fr); gap: 14px; margin-bottom: 14px; }
@media (max-width: 960px) { .stat-row { grid-template-columns: repeat(2, 1fr); } }
.stat-card { border-radius: 8px; }
.stat-label { font-size: 13px; color: var(--el-text-color-secondary); margin-bottom: 6px; }
.stat-value { font-size: 24px; font-weight: 700; }
.search-bar { background: var(--el-fill-color-blank); padding: 14px 16px 0; border-radius: 8px; margin-bottom: 14px; }
.table-card { background: var(--el-fill-color-blank); padding: 14px 16px; border-radius: 8px; }
.toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; gap: 8px; }
.section-title { font-size: 15px; font-weight: 600; }
.pager { margin-top: 14px; justify-content: flex-end; }
.sub-txt { font-size: 11px; color: var(--el-text-color-secondary); }
.sub-inline { font-size: 11px; color: var(--el-text-color-secondary); margin-left: 3px; }
.muted { color: var(--el-text-color-placeholder); font-size: 12px; }
.m-title-main { flex: 1; min-width: 0; }
.tel-link { color: var(--el-color-primary); text-decoration: none; font-weight: 500; }
@media (max-width: 767px) {
  .biz-switch-bar { padding: 10px 12px; gap: 8px; }
  .biz-buttons { width: 100%; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .biz-buttons .el-button { margin-left: 0; width: 100%; padding-inline: 8px; font-size: 13px; }
}
</style>
