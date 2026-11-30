<template>
  <div class="page-container map-page">
    <!-- 顶部模式切换 + 筛选栏 -->
    <div class="map-top-bar">
      <div class="mode-tabs">
        <el-button :type="mapMode === 'LEASE_PARK' ? 'primary' : 'default'" @click="switchMode('LEASE_PARK')">
          <span class="tab-long">租仓业务地图（广州产业园 {{ parks.length }}）</span>
          <span class="tab-short">产业园({{ parks.length }})</span>
        </el-button>
        <el-button :type="mapMode === 'SHIPPING' ? 'warning' : 'default'" @click="switchMode('SHIPPING')">
          <span class="tab-long">发货线索地图（发货线索 {{ shippingLeads.length }} / 电商客户 {{ ecommerceCustomers.length }}）</span>
          <span class="tab-short">发货({{ shippingLeads.length + ecommerceCustomers.length }})</span>
        </el-button>
        <el-button :type="mapMode === 'ALL' ? 'success' : 'default'" @click="switchMode('ALL')">
          <span class="tab-long">全量点位总览（含渠道 {{ channels.length }} / 租仓客户 {{ leaseCustomers.length }}）</span>
          <span class="tab-short">全量({{ parks.length + shippingLeads.length + ecommerceCustomers.length + leaseLeads.length + leaseCustomers.length + channels.length }})</span>
        </el-button>
      </div>

      <div class="map-actions">
        <div class="map-filter-group">
          <el-select v-model="districtFilter" placeholder="全广州市" clearable size="small" class="district-sel" @change="loadData">
            <el-option v-for="d in GUANGZHOU_DISTRICTS" :key="d" :label="d" :value="d" />
          </el-select>
          <el-input
            v-model="keyword"
            size="small"
            clearable
            placeholder="搜索产业园 / 客户 / 行业"
            class="kw-input"
            @keyup.enter="loadData"
          />
          <el-button size="small" @click="loadData">筛选</el-button>
        </div>
        <div class="map-pin-group">
          <el-button size="small" type="info" plain :loading="locating" @click="locateMe">
            <el-icon><Aim /></el-icon>自动定位
          </el-button>
          <el-button
            size="small"
            :type="pinMode === 'PARK' ? 'danger' : 'primary'"
            @click="togglePinMode('PARK')"
          >
            <el-icon><Plus /></el-icon>{{ pinMode === 'PARK' ? '取消标点' : '标点产业园' }}
          </el-button>
          <el-button
            size="small"
            :type="pinMode === 'SHIPPING_LEAD' ? 'danger' : 'warning'"
            @click="togglePinMode('SHIPPING_LEAD')"
          >
            <el-icon><Location /></el-icon>{{ pinMode === 'SHIPPING_LEAD' ? '取消标点' : '标点发货线索' }}
          </el-button>
        </div>
      </div>
    </div>

    <el-alert
      v-if="pinMode"
      :title="pinMode === 'PARK'
        ? '标点模式已开启：请在下方广州地图上直接点击您考察的产业园位置（也可先点「自动定位」直接标在当前所在产业园），系统将弹出产业园考察登记表。'
        : '标点模式已开启：请在地图上直接点击发货线索/电商客户所在位置，系统将弹出快速建档弹窗。'"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 10px"
    />

    <!-- 主体：左侧高德地图 + 右侧点位列表/详情 -->
    <div class="map-workspace">
      <div class="map-canvas-wrap">
        <div class="legend-strip">
          <span><i class="dot dot-park-done" />产业园(已考察)</span>
          <span><i class="dot dot-park-todo" />产业园(待考察)</span>
          <span><i class="dot dot-ship-visited" />发货线索(已拜访)</span>
          <span><i class="dot dot-ship-unvisited" />发货线索(未拜访)</span>
          <span><i class="dot dot-cust" />客户</span>
          <span><i class="dot dot-channel" />渠道人员</span>
        </div>
        <div ref="mapEl" class="amap-canvas" v-loading="mapLoading" />
      </div>

      <div class="map-side">
        <div class="side-head">
          <strong>{{ sideTitle }}（{{ sideItems.length }}）</strong>
          <span class="muted">点击任意条目飞往地图位置</span>
        </div>
        <div class="side-list">
          <div
            v-for="item in sideItems"
            :key="`${item._kind}-${item.id}`"
            class="side-item"
            :class="{ active: selectedItem && selectedItem._kind === item._kind && selectedItem.id === item.id }"
            @click="focusItem(item)"
          >
            <div class="si-top">
              <span class="si-name">{{ item._title }}</span>
              <el-tag size="small" :type="item._tagType" effect="plain">{{ item._tag }}</el-tag>
            </div>
            <div class="si-sub">{{ item._sub }}</div>
            <div class="si-foot">
              <span class="si-addr">{{ item.address || item.region || '广州市' }}</span>
              <div class="si-ops" @click.stop>
                <el-button v-if="item._kind === 'PARK'" link type="primary" size="small" @click="openParkDialog(item)">编辑</el-button>
                <el-button
                  v-if="item._kind === 'SHIPPING_LEAD' || item._kind === 'ECOM_CUST'"
                  link
                  :type="item.visited === 1 ? 'info' : 'success'"
                  size="small"
                  @click="toggleItemVisited(item)"
                >
                  {{ item.visited === 1 ? '改未拜访' : '标记已拜访' }}
                </el-button>
                <el-popconfirm v-if="item._kind === 'PARK'" title="确认删除该产业园点位？" @confirm="removePark(item.id)">
                  <template #reference><el-button link type="danger" size="small">删除</el-button></template>
                </el-popconfirm>
              </div>
            </div>
          </div>
          <el-empty v-if="!sideItems.length" description="当前筛选条件下暂无已定位点位，可点上方按钮在地图标点新增" :image-size="68" />
        </div>
      </div>
    </div>

    <!-- 选中点位详情抽屉 -->
    <el-drawer v-model="detailVisible" :title="selectedItem?._title || '点位详情'" size="460px">
      <template v-if="selectedItem">
        <template v-if="selectedItem._kind === 'PARK'">
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="产业园名称">{{ selectedItem.parkName }}</el-descriptions-item>
            <el-descriptions-item label="行政区 / 地址">{{ selectedItem.district || '' }} {{ selectedItem.address || '-' }}</el-descriptions-item>
            <el-descriptions-item label="考察状态">
              <el-tag :type="selectedItem.visitStatus === 1 ? 'success' : 'info'" size="small">
                {{ selectedItem.visitStatus === 1 ? '已考察' : '待考察' }}
              </el-tag>
              <span v-if="selectedItem.visitDate" style="margin-left: 8px">{{ selectedItem.visitDate }} · {{ selectedItem.visitorName || '' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="使用性质">{{ selectedItem.usageNature || '-' }}</el-descriptions-item>
            <el-descriptions-item label="总面积 / 空置面积">{{ selectedItem.totalArea || '-' }} / {{ selectedItem.vacantArea || '-' }}</el-descriptions-item>
            <el-descriptions-item label="建筑结构 / 层高 / 承重">{{ selectedItem.buildingStructure || '-' }} · 层高 {{ selectedItem.floorHeight || '-' }} · 承重 {{ selectedItem.floorLoad || '-' }}</el-descriptions-item>
            <el-descriptions-item label="消防等级 / 装卸月台">{{ selectedItem.fireGrade || '-' }} / {{ selectedItem.loadingDock || '-' }}</el-descriptions-item>
            <el-descriptions-item label="租金 / 物业费">{{ selectedItem.rentPrice || '-' }} / {{ selectedItem.propertyFee || '-' }}</el-descriptions-item>
            <el-descriptions-item label="起租面积 / 免租政策">{{ selectedItem.minLeaseArea || '-' }} / {{ selectedItem.rentFreePolicy || '-' }}</el-descriptions-item>
            <el-descriptions-item label="运营方 / 出租率">{{ selectedItem.operatorName || '-' }}（出租率 {{ selectedItem.occupancyRate || '-' }}）</el-descriptions-item>
            <el-descriptions-item label="联系人 / 电话">{{ selectedItem.contactName || '-' }} {{ selectedItem.contactPhone || '' }}</el-descriptions-item>
            <el-descriptions-item label="主要入驻企业">{{ selectedItem.mainTenants || '-' }}</el-descriptions-item>
            <el-descriptions-item label="优势亮点">{{ selectedItem.advantageDesc || '-' }}</el-descriptions-item>
            <el-descriptions-item label="考察备注">{{ selectedItem.remark || '-' }}</el-descriptions-item>
          </el-descriptions>
          <div style="margin-top: 14px; display: flex; gap: 8px">
            <el-button type="primary" @click="openParkDialog(selectedItem)">编辑考察信息</el-button>
            <el-button @click="openAmapNav(selectedItem.lng, selectedItem.lat, selectedItem.parkName)">高德导航</el-button>
          </div>
        </template>

        <template v-else-if="selectedItem._kind === 'SHIPPING_LEAD' || selectedItem._kind === 'LEASE_LEAD'">
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="线索类型">
              <el-tag :type="selectedItem._kind === 'SHIPPING_LEAD' ? 'warning' : 'primary'" size="small">
                {{ selectedItem._kind === 'SHIPPING_LEAD' ? '发货线索' : '租仓线索' }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="公司/店铺">{{ selectedItem.company || '-' }}</el-descriptions-item>
            <el-descriptions-item label="联系人 / 电话">{{ selectedItem.contact || '-' }} {{ selectedItem.phone || '' }}</el-descriptions-item>
            <el-descriptions-item label="主营品类/行业">{{ selectedItem.goodsType || '-' }}</el-descriptions-item>
            <el-descriptions-item label="日均/月单量">{{ selectedItem.orderVolume || '-' }}</el-descriptions-item>
            <el-descriptions-item label="面积/预算">{{ selectedItem.demandArea || '-' }} / {{ selectedItem.budgetPrice || '-' }}</el-descriptions-item>
            <el-descriptions-item label="拜访状态">
              <el-tag :type="selectedItem.visited === 1 ? 'success' : 'danger'" size="small">
                {{ selectedItem.visited === 1 ? '已拜访' : '未拜访' }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="跟进进度">{{ selectedItem.stagePercent ?? 15 }}%</el-descriptions-item>
            <el-descriptions-item label="负责人">{{ selectedItem.ownerName || '-' }}</el-descriptions-item>
            <el-descriptions-item label="地址">{{ selectedItem.address || selectedItem.region || '-' }}</el-descriptions-item>
            <el-descriptions-item label="备注">{{ selectedItem.remark || '-' }}</el-descriptions-item>
          </el-descriptions>
          <div style="margin-top: 14px; display: flex; gap: 8px; flex-wrap: wrap">
            <el-button type="success" @click="toggleItemVisited(selectedItem)">
              {{ selectedItem.visited === 1 ? '标记为未拜访' : '标记为已拜访' }}
            </el-button>
            <el-button @click="openAmapNav(selectedItem.lng, selectedItem.lat, selectedItem.company || selectedItem.contact)">高德导航</el-button>
          </div>
        </template>

        <template v-else>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="类型">{{ selectedItem._tag }}</el-descriptions-item>
            <el-descriptions-item label="名称">{{ selectedItem._title }}</el-descriptions-item>
            <el-descriptions-item label="联系人 / 电话">
              {{ selectedItem.contact || '-' }}
              <a v-if="selectedItem.phone" :href="`tel:${selectedItem.phone}`" class="tel-link" style="margin-left: 6px">{{ selectedItem.phone }}</a>
            </el-descriptions-item>
            <el-descriptions-item v-if="selectedItem.industry" label="行业/品类">{{ selectedItem.industry }}</el-descriptions-item>
            <el-descriptions-item v-if="selectedItem.dailyOrders" label="日均单量">{{ selectedItem.dailyOrders }}</el-descriptions-item>
            <el-descriptions-item v-if="selectedItem.visited != null" label="是否已拜访">
              <el-tag :type="selectedItem.visited === 1 ? 'success' : 'warning'" size="small">{{ selectedItem.visited === 1 ? '已拜访' : '未拜访' }}</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="地址">{{ selectedItem.address || selectedItem.region || '-' }}</el-descriptions-item>
            <el-descriptions-item label="备注">{{ selectedItem.remark || '-' }}</el-descriptions-item>
          </el-descriptions>
          <div style="margin-top: 14px; display: flex; gap: 8px; flex-wrap: wrap">
            <el-button v-if="selectedItem._kind === 'ECOM_CUST' || selectedItem._kind === 'LEASE_CUST'" type="success" @click="toggleItemVisited(selectedItem)">
              {{ selectedItem.visited === 1 ? '标记为未拜访' : '标记为已拜访' }}
            </el-button>
            <el-button @click="openAmapNav(selectedItem.lng, selectedItem.lat, selectedItem._title)">高德导航</el-button>
          </div>
        </template>
      </template>
    </el-drawer>

    <!-- 新增/编辑广州市产业园考察弹窗 -->
    <el-dialog v-model="parkDlg.visible" :title="parkForm.id ? '编辑产业园考察信息' : '新增产业园考察点位'" width="820px" top="4vh" destroy-on-close>
      <el-form :model="parkForm" label-width="110px" size="small">
        <el-divider content-position="left">定位与基本概况</el-divider>
        <el-row :gutter="14">
          <el-col :span="12">
            <el-form-item label="产业园名称" required>
              <el-input v-model="parkForm.parkName" placeholder="如：白云XX云仓物流园" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="所属行政区">
              <el-select v-model="parkForm.district" clearable filterable placeholder="选择广州市行政区" style="width: 100%">
                <el-option v-for="d in GUANGZHOU_DISTRICTS" :key="d" :label="d" :value="d" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="详细地址">
              <el-input v-model="parkForm.address" placeholder="详细街道门牌地址" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="地图坐标" required>
              <AmapLocationPicker
                v-model:lng="parkForm.lng"
                v-model:lat="parkForm.lat"
                v-model:address="parkForm.address"
                @picked="(p) => { if (p.district) parkForm.district = p.district }"
              />
            </el-form-item>
          </el-col>
        </el-row>

        <el-divider content-position="left">建筑信息</el-divider>
        <el-row :gutter="14">
          <el-col :span="8"><el-form-item label="总建筑面积"><el-input v-model="parkForm.totalArea" placeholder="如：80000㎡" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="空置可租面积"><el-input v-model="parkForm.vacantArea" placeholder="如：12000㎡" /></el-form-item></el-col>
          <el-col :span="8">
            <el-form-item label="建筑结构">
              <el-select v-model="parkForm.buildingStructure" allow-create filterable clearable style="width: 100%">
                <el-option v-for="v in ['单层钢构高标库', '双层坡道库', '多层电梯库', '丙二类高标仓', '标准厂房', '综合产业园']" :key="v" :label="v" :value="v" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8"><el-form-item label="层高"><el-input v-model="parkForm.floorHeight" placeholder="如：首层9m/楼上6.5m" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="地面承重"><el-input v-model="parkForm.floorLoad" placeholder="如：3吨/㎡" /></el-form-item></el-col>
          <el-col :span="8">
            <el-form-item label="消防等级">
              <el-select v-model="parkForm.fireGrade" allow-create filterable clearable style="width: 100%">
                <el-option v-for="v in ['丙二类', '丙一类', '丁类', '戊类', '普通厂房消防']" :key="v" :label="v" :value="v" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24"><el-form-item label="月台/装卸配置"><el-input v-model="parkForm.loadingDock" placeholder="如：双面高台+电动升降平台+12米大雨棚" /></el-form-item></el-col>
        </el-row>

        <el-divider content-position="left">运营信息与使用性质</el-divider>
        <el-row :gutter="14">
          <el-col :span="8">
            <el-form-item label="使用性质">
              <el-select v-model="parkForm.usageNature" allow-create filterable clearable style="width: 100%">
                <el-option v-for="v in ['物流仓储', '电商云仓', '生产制造', '商贸批发', '冷链物流', '综合产业园']" :key="v" :label="v" :value="v" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8"><el-form-item label="运营方/业主"><el-input v-model="parkForm.operatorName" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="当前出租率"><el-input v-model="parkForm.occupancyRate" placeholder="如：85%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="园区联系人"><el-input v-model="parkForm.contactName" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="联系电话"><el-input v-model="parkForm.contactPhone" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="主要入驻企业"><el-input v-model="parkForm.mainTenants" placeholder="如：美妆云仓/快运分拨" /></el-form-item></el-col>
        </el-row>

        <el-divider content-position="left">租金情况与考察记录</el-divider>
        <el-row :gutter="14">
          <el-col :span="8"><el-form-item label="租金报价"><el-input v-model="parkForm.rentPrice" placeholder="如：28-35元/㎡·月" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="物业管理费"><el-input v-model="parkForm.propertyFee" placeholder="如：4.5元/㎡·月" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="起租面积"><el-input v-model="parkForm.minLeaseArea" placeholder="如：1000㎡起租" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="免租/优惠政策"><el-input v-model="parkForm.rentFreePolicy" placeholder="如：签3年免租2个月" /></el-form-item></el-col>
          <el-col :span="12">
            <el-form-item label="考察状态">
              <el-radio-group v-model="parkForm.visitStatus">
                <el-radio :value="1">已实地考察</el-radio>
                <el-radio :value="0">待考察</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="8"><el-form-item label="考察日期"><el-date-picker v-model="parkForm.visitDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item label="考察人"><el-input v-model="parkForm.visitorName" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="优势亮点"><el-input v-model="parkForm.advantageDesc" type="textarea" :rows="2" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="考察备注"><el-input v-model="parkForm.remark" type="textarea" :rows="2" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="parkDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="parkDlg.saving" @click="savePark">保存产业园</el-button>
      </template>
    </el-dialog>

    <!-- 地图快速新增发货线索弹窗 -->
    <el-dialog v-model="leadDlg.visible" title="地图标点新增发货线索（电商/云仓发货客户）" width="680px" destroy-on-close>
      <el-form :model="leadForm" label-width="105px" size="small">
        <el-row :gutter="12">
          <el-col :span="12"><el-form-item label="客户/公司名" required><el-input v-model="leadForm.company" placeholder="公司名或电商店铺名" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="联系人" required><el-input v-model="leadForm.contact" placeholder="如：王总" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="联系电话"><el-input v-model="leadForm.phone" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="行业/主营品类"><el-input v-model="leadForm.goodsType" placeholder="如：美妆护肤/食品饮料" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="日均单量"><el-input v-model="leadForm.orderVolume" placeholder="如：1000-3000单/天" /></el-form-item></el-col>
          <el-col :span="12">
            <el-form-item label="是否已拜访">
              <el-radio-group v-model="leadForm.visited">
                <el-radio :value="1">已拜访</el-radio>
                <el-radio :value="0">未拜访</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12"><el-form-item label="负责人"><el-input v-model="leadForm.ownerName" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="地址"><el-input v-model="leadForm.address" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item label="备注"><el-input v-model="leadForm.remark" type="textarea" :rows="2" /></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="leadDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="leadDlg.saving" @click="saveQuickShippingLead">保存发货线索</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Aim, Location, Plus } from '@element-plus/icons-vue'
import { invMapApi, leadApi } from '@/api/crm'
import { GUANGZHOU_CENTER, GUANGZHOU_DISTRICTS, loadAMap, locateCurrentPosition, reverseGeocode } from '@/utils/amap'
import { parkToday } from '@/utils/parkDate'
import AmapLocationPicker from './AmapLocationPicker.vue'

const mapMode = ref('LEASE_PARK') // LEASE_PARK | SHIPPING | ALL
const districtFilter = ref('')
const keyword = ref('')
const pinMode = ref('') // '' | 'PARK' | 'SHIPPING_LEAD'
const mapEl = ref(null)
const mapLoading = ref(false)
const locating = ref(false)

const parks = ref([])
const shippingLeads = ref([])
const leaseLeads = ref([])
const customers = ref([])
const channels = ref([])

const ecommerceCustomers = computed(() => customers.value.filter((c) => c.bizType === 'ECOMMERCE'))
const leaseCustomers = computed(() => customers.value.filter((c) => c.bizType !== 'ECOMMERCE'))

const selectedItem = ref(null)
const detailVisible = ref(false)

let amapLib = null
let mapInstance = null
let activeMarkers = []
let myLocationMarker = null

function escapeHtml(s) {
  return String(s || '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
}

const sideTitle = computed(() => {
  if (mapMode.value === 'LEASE_PARK') return '广州产业园考察点'
  if (mapMode.value === 'SHIPPING') return '发货线索与电商客户'
  return '全部已定位招商点位'
})

const sideItems = computed(() => {
  const parkRows = parks.value.map((p) => ({
    ...p,
    _kind: 'PARK',
    _title: p.parkName,
    _tag: p.visitStatus === 1 ? '已考察' : '待考察',
    _tagType: p.visitStatus === 1 ? 'success' : 'info',
    _sub: [p.district, p.usageNature, p.rentPrice ? `租金 ${p.rentPrice}` : ''].filter(Boolean).join(' · ') || '产业园考察点'
  }))
  const shipRows = shippingLeads.value.map((l) => ({
    ...l,
    _kind: 'SHIPPING_LEAD',
    _title: l.company || l.contact || l.leadNo,
    _tag: l.visited === 1 ? '已拜访' : '未拜访',
    _tagType: l.visited === 1 ? 'success' : 'danger',
    _sub: [l.goodsType, l.orderVolume ? `单量 ${l.orderVolume}` : '', `进度 ${l.stagePercent ?? 15}%`].filter(Boolean).join(' · ')
  }))
  const ecomCustRows = ecommerceCustomers.value.map((c) => ({
    ...c,
    _kind: 'ECOM_CUST',
    _title: c.name,
    _tag: c.visited === 1 ? '电商客户·已拜访' : '电商客户·未拜访',
    _tagType: c.visited === 1 ? 'success' : 'warning',
    _sub: [c.industry || c.productCategories, c.dailyOrders ? `日单 ${c.dailyOrders}` : ''].filter(Boolean).join(' · ')
  }))
  const leaseCustRows = leaseCustomers.value.map((c) => ({
    ...c,
    _kind: 'LEASE_CUST',
    _title: c.name,
    _tag: '租仓客户',
    _tagType: 'primary',
    _sub: [c.demandArea ? `需求 ${c.demandArea}` : '', c.contact].filter(Boolean).join(' · ')
  }))
  const leaseLeadRows = leaseLeads.value.map((l) => ({
    ...l,
    _kind: 'LEASE_LEAD',
    _title: l.company || l.contact || l.leadNo,
    _tag: '租仓线索',
    _tagType: 'primary',
    _sub: [l.demandArea ? `面积 ${l.demandArea}` : '', `进度 ${l.stagePercent ?? 15}%`].filter(Boolean).join(' · ')
  }))
  const channelRows = channels.value.map((ch) => ({
    ...ch,
    _kind: 'CHANNEL',
    _title: ch.name,
    _tag: `渠道·${ch.channelCategory || '中介'}`,
    _tagType: 'info',
    _sub: [ch.contact, ch.phone].filter(Boolean).join(' · ')
  }))

  if (mapMode.value === 'LEASE_PARK') return parkRows
  if (mapMode.value === 'SHIPPING') return [...shipRows, ...ecomCustRows]
  return [...parkRows, ...shipRows, ...ecomCustRows, ...leaseLeadRows, ...leaseCustRows, ...channelRows]
})

function markerColor(item) {
  if (item._kind === 'PARK') return item.visitStatus === 1 ? '#1d4ed8' : '#64748b'
  if (item._kind === 'SHIPPING_LEAD') return item.visited === 1 ? '#059669' : '#ea580c'
  if (item._kind === 'ECOM_CUST' || item._kind === 'LEASE_CUST') return '#7c3aed'
  if (item._kind === 'CHANNEL') return '#0891b2'
  return '#2563eb'
}

function renderMarkers() {
  if (!mapInstance || !amapLib) return
  if (activeMarkers.length) {
    mapInstance.remove(activeMarkers)
    activeMarkers = []
  }
  for (const item of sideItems.value) {
    if (item.lng == null || item.lat == null) continue
    const color = markerColor(item)
    const labelText = escapeHtml(String(item._title || '').slice(0, 12))
    const html = `<div style="display:flex;align-items:center;gap:4px;background:${color};color:#fff;padding:3px 8px;border-radius:999px;font-size:12px;font-weight:600;white-space:nowrap;box-shadow:0 2px 8px rgba(0,0,0,0.28);border:2px solid #fff;">${labelText}</div>`
    const m = new amapLib.Marker({
      position: [Number(item.lng), Number(item.lat)],
      content: html,
      offset: new amapLib.Pixel(-24, -14)
    })
    m.on('click', () => {
      selectedItem.value = item
      detailVisible.value = true
    })
    activeMarkers.push(m)
  }
  if (activeMarkers.length) {
    mapInstance.add(activeMarkers)
  }
}

async function loadData() {
  const res = await invMapApi.overview({
    district: districtFilter.value || undefined,
    keyword: keyword.value?.trim() || undefined
  })
  parks.value = res?.parks || []
  shippingLeads.value = res?.shippingLeads || []
  leaseLeads.value = res?.leaseLeads || []
  customers.value = res?.customers || []
  channels.value = res?.channels || []
  renderMarkers()
}

function switchMode(m) {
  mapMode.value = m
  renderMarkers()
}

function togglePinMode(mode) {
  pinMode.value = pinMode.value === mode ? '' : mode
}

function focusItem(item) {
  selectedItem.value = item
  detailVisible.value = true
  if (mapInstance && item.lng != null && item.lat != null) {
    mapInstance.setZoomAndCenter(15, [Number(item.lng), Number(item.lat)])
  }
}

async function locateMe() {
  locating.value = true
  try {
    const pos = await locateCurrentPosition(amapLib)
    if (mapInstance && amapLib) {
      mapInstance.setZoomAndCenter(15, [pos.lng, pos.lat])
      if (myLocationMarker) mapInstance.remove(myLocationMarker)
      myLocationMarker = new amapLib.Marker({
        position: [pos.lng, pos.lat],
        content: '<div style="width:16px;height:16px;border-radius:50%;background:#2563eb;border:3px solid #fff;box-shadow:0 0 0 6px rgba(37,99,235,0.28);"></div>',
        offset: new amapLib.Pixel(-8, -8),
        zIndex: 120
      })
      mapInstance.add(myLocationMarker)
    }
    ElMessage.success(`已定位到当前位置（${pos.address || `${pos.lng}, ${pos.lat}`}）`)
    if (pinMode.value === 'PARK') {
      openParkDialog({ lng: pos.lng, lat: pos.lat, address: pos.address, district: pos.district, visitStatus: 1 })
      pinMode.value = ''
    } else if (pinMode.value === 'SHIPPING_LEAD') {
      openQuickLeadDialog({ lng: pos.lng, lat: pos.lat, address: pos.address, region: pos.region })
      pinMode.value = ''
    }
  } catch (e) {
    ElMessage.warning(e?.message || '自动定位失败，可直接在地图点击选点')
  } finally {
    locating.value = false
  }
}

// ---------- 产业园考察弹窗 ----------
const parkDlg = reactive({ visible: false, saving: false })
const parkForm = reactive({})

function openParkDialog(src = {}) {
  Object.keys(parkForm).forEach((k) => delete parkForm[k])
  Object.assign(parkForm, {
    id: src.id || null,
    parkName: src.parkName || '',
    district: src.district || '',
    address: src.address || '',
    lng: src.lng ?? null,
    lat: src.lat ?? null,
    totalArea: src.totalArea || '',
    vacantArea: src.vacantArea || '',
    buildingStructure: src.buildingStructure || '',
    floorHeight: src.floorHeight || '',
    floorLoad: src.floorLoad || '',
    fireGrade: src.fireGrade || '',
    loadingDock: src.loadingDock || '',
    usageNature: src.usageNature || '',
    operatorName: src.operatorName || '',
    contactName: src.contactName || '',
    contactPhone: src.contactPhone || '',
    occupancyRate: src.occupancyRate || '',
    mainTenants: src.mainTenants || '',
    rentPrice: src.rentPrice || '',
    propertyFee: src.propertyFee || '',
    minLeaseArea: src.minLeaseArea || '',
    rentFreePolicy: src.rentFreePolicy || '',
    visitStatus: src.visitStatus ?? 1,
    visitDate: src.visitDate || parkToday(),
    visitorName: src.visitorName || '',
    advantageDesc: src.advantageDesc || '',
    remark: src.remark || ''
  })
  parkDlg.visible = true
}

async function savePark() {
  if (!parkForm.parkName?.trim()) return ElMessage.warning('请填写产业园名称')
  if (parkForm.lng == null || parkForm.lat == null) return ElMessage.warning('请先定位产业园坐标')
  parkDlg.saving = true
  try {
    if (parkForm.id) await invMapApi.updatePark({ ...parkForm })
    else await invMapApi.addPark({ ...parkForm })
    ElMessage.success('产业园考察点位已保存')
    parkDlg.visible = false
    detailVisible.value = false
    await loadData()
  } finally {
    parkDlg.saving = false
  }
}

async function removePark(id) {
  await invMapApi.removePark(id)
  ElMessage.success('已删除产业园点位')
  detailVisible.value = false
  await loadData()
}

// ---------- 地图快速新增发货线索 ----------
const leadDlg = reactive({ visible: false, saving: false })
const leadForm = reactive({})

function openQuickLeadDialog(pos = {}) {
  Object.keys(leadForm).forEach((k) => delete leadForm[k])
  Object.assign(leadForm, {
    leadCategory: 'SHIPPING',
    registerDate: parkToday(),
    company: '',
    contact: '',
    phone: '',
    goodsType: '',
    orderVolume: '',
    ownerName: '',
    visited: 0,
    status: 1,
    stagePercent: 15,
    region: pos.region || '广州市',
    address: pos.address || '',
    lng: pos.lng ?? null,
    lat: pos.lat ?? null,
    remark: ''
  })
  leadDlg.visible = true
}

async function saveQuickShippingLead() {
  if (!leadForm.company?.trim() && !leadForm.contact?.trim()) return ElMessage.warning('请填写客户/公司名称和联系人')
  if (!leadForm.contact?.trim()) leadForm.contact = leadForm.company.trim()
  leadDlg.saving = true
  try {
    await leadApi.add({ ...leadForm })
    ElMessage.success('发货线索已新增并落图')
    leadDlg.visible = false
    mapMode.value = 'SHIPPING'
    await loadData()
  } finally {
    leadDlg.saving = false
  }
}

async function toggleItemVisited(item) {
  const next = item.visited === 1 ? 0 : 1
  if (item._kind === 'ECOM_CUST' || item._kind === 'LEASE_CUST') {
    await invMapApi.markCustomerVisited(item.id, next)
  } else {
    await invMapApi.markLeadVisited(item.id, next)
  }
  ElMessage.success(next === 1 ? '已标记为已拜访' : '已改为未拜访')
  await loadData()
  if (selectedItem.value && selectedItem.value.id === item.id && selectedItem.value._kind === item._kind) {
    selectedItem.value = { ...selectedItem.value, visited: next }
  }
}

function openAmapNav(lng, lat, name) {
  if (lng == null || lat == null) return
  window.open(`https://uri.amap.com/marker?position=${lng},${lat}&name=${encodeURIComponent(name || '目的地')}`, '_blank', 'noopener')
}

onMounted(async () => {
  mapLoading.value = true
  try {
    amapLib = await loadAMap()
    mapInstance = new amapLib.Map(mapEl.value, {
      zoom: 11,
      center: GUANGZHOU_CENTER,
      viewMode: '2D'
    })
    if (amapLib.Scale) mapInstance.addControl(new amapLib.Scale())
    if (amapLib.ToolBar) mapInstance.addControl(new amapLib.ToolBar())

    mapInstance.on('click', async (e) => {
      if (!pinMode.value) return
      const lng = +e.lnglat.getLng().toFixed(6)
      const lat = +e.lnglat.getLat().toFixed(6)
      const geo = await reverseGeocode(amapLib, lng, lat)
      const mode = pinMode.value
      pinMode.value = ''
      if (mode === 'PARK') {
        openParkDialog({ lng, lat, address: geo.address, district: geo.district, visitStatus: 1 })
      } else {
        openQuickLeadDialog({ lng, lat, address: geo.address, region: geo.region || '广州市' })
      }
    })
  } catch (e) {
    ElMessage.error(e?.message || '高德地图初始化失败')
  } finally {
    mapLoading.value = false
  }
  await loadData()
})

onBeforeUnmount(() => {
  if (mapInstance) {
    try { mapInstance.destroy() } catch { /* ignore */ }
    mapInstance = null
  }
})
</script>

<style scoped>
.map-page { display: flex; flex-direction: column; gap: 10px; }
.map-top-bar {
  display: flex; align-items: center; justify-content: space-between;
  flex-wrap: wrap; gap: 10px;
  padding: 12px 14px; background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color-lighter); border-radius: 10px;
}
.mode-tabs { display: flex; gap: 8px; flex-wrap: wrap; }
.tab-short { display: none; }
.map-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.map-filter-group, .map-pin-group { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.district-sel { width: 118px; }
.kw-input { width: 190px; }
.map-workspace { display: grid; grid-template-columns: 1fr 340px; gap: 12px; min-height: 640px; }
@media (max-width: 1080px) {
  .map-workspace { grid-template-columns: 1fr; min-height: auto; }
}
.map-canvas-wrap {
  position: relative; border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px; overflow: hidden; background: #fff;
}
.legend-strip {
  position: absolute; top: 10px; left: 10px; right: 10px; z-index: 10;
  display: flex; flex-wrap: wrap; gap: 8px 10px; width: fit-content; max-width: calc(100% - 20px);
  padding: 6px 10px; border-radius: 8px; font-size: 12px;
  background: rgba(255, 255, 255, 0.94); box-shadow: 0 2px 8px rgba(0, 0, 0, 0.12);
}
.legend-strip span { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
.dot { display: inline-block; width: 9px; height: 9px; border-radius: 50%; flex-shrink: 0; }
.dot-park-done { background: #1d4ed8; }
.dot-park-todo { background: #64748b; }
.dot-ship-visited { background: #059669; }
.dot-ship-unvisited { background: #ea580c; }
.dot-cust { background: #7c3aed; }
.dot-channel { background: #0891b2; }
.amap-canvas { width: 100%; height: 640px; }
.map-side {
  display: flex; flex-direction: column; max-height: 640px;
  background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color-lighter); border-radius: 10px; overflow: hidden;
}
.side-head {
  padding: 10px 12px; border-bottom: 1px solid var(--el-border-color-lighter);
  display: flex; justify-content: space-between; align-items: center; font-size: 13px;
}
.side-list { flex: 1; overflow-y: auto; padding: 8px; display: flex; flex-direction: column; gap: 8px; }
.side-item {
  padding: 10px 11px; border-radius: 8px; cursor: pointer;
  border: 1px solid var(--el-border-color-lighter); transition: all 0.15s;
}
.side-item:hover, .side-item.active { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.si-top { display: flex; justify-content: space-between; align-items: center; gap: 6px; margin-bottom: 4px; }
.si-name { font-weight: 600; font-size: 13.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.si-sub { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 4px; }
.si-foot { display: flex; justify-content: space-between; align-items: center; gap: 6px; font-size: 11.5px; color: var(--el-text-color-placeholder); }
.si-addr { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }
.si-ops { display: flex; gap: 4px; flex-shrink: 0; }
.muted { font-size: 12px; color: var(--el-text-color-secondary); }
.tel-link { color: var(--el-color-primary); text-decoration: none; font-weight: 500; }

@media (max-width: 767px) {
  .map-top-bar { padding: 10px; gap: 8px; }
  .tab-long { display: none; }
  .tab-short { display: inline; }
  .mode-tabs { width: 100%; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 6px; }
  .mode-tabs .el-button { margin-left: 0; width: 100%; padding: 6px 4px; font-size: 12.5px; }
  .map-actions { width: 100%; flex-direction: column; align-items: stretch; gap: 8px; }
  .map-filter-group { width: 100%; display: grid; grid-template-columns: 98px 1fr auto; gap: 6px; }
  .district-sel, .kw-input { width: 100% !important; }
  .map-pin-group { width: 100%; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 6px; }
  .map-pin-group .el-button { margin-left: 0; width: 100%; padding: 6px 4px; font-size: 12px; }
  .amap-canvas { height: 48dvh; min-height: 300px; max-height: 430px; }
  .legend-strip {
    flex-wrap: nowrap; overflow-x: auto; scrollbar-width: none;
    top: 8px; left: 8px; right: 8px; max-width: calc(100% - 16px);
    padding: 5px 8px; font-size: 11px; gap: 8px;
  }
  .legend-strip::-webkit-scrollbar { display: none; }
  .map-side { max-height: 420px; }
}
</style>
