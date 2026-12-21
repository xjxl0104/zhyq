<template>
  <view>
    <!-- 1 客户信息 -->
    <view class="group first">
      <view class="group-title"><text class="bar" />客户信息</view>
      <input class="input" v-model="form.name" maxlength="100" placeholder="公司名称 *" />
      <input class="input" v-model="form.brandName" maxlength="100" placeholder="品牌名称（选填）" />
      <input class="input" v-model="form.contact" maxlength="50" placeholder="对接人（选填）" />
      <input class="input" v-model="form.phone" type="number" maxlength="11" :placeholder="Number(form.serviceType) === 4 ? '联系手机（选填）' : '联系手机 *'" />
      <input v-if="Number(form.serviceType) !== 4" class="input" v-model.trim="form.creditCode" maxlength="18" placeholder="统一社会信用代码（选填，询价/签约前补填）" />
    </view>

    <!-- 2 现有仓配现状 -->
    <view class="group">
      <view class="group-title"><text class="bar" />现有仓配现状 <text class="muted">选填</text></view>
      <view class="sub-title first-sub">目前仓配方式 <text class="muted">单选</text><text v-if="form.requirements.warehouseMode" class="clear-choice" @click="clearRange('warehouseMode')">清除</text></view>
      <radio-group class="choices" @change="e => form.requirements.warehouseMode = e.detail.value">
        <label v-for="mode in WAREHOUSE_MODES" :key="mode" class="choice"><radio :value="mode" :checked="form.requirements.warehouseMode === mode" color="#3857f5" /><text>{{ mode }}</text></label>
      </radio-group>
      <view class="sub-title">目前合作的快递公司 <text class="muted">可多选</text></view>
      <checkbox-group class="choices" @change="e => form.requirements.currentCouriers = exclusiveNone(form.requirements.currentCouriers, e.detail.value)">
        <label v-for="item in COURIERS" :key="item" class="choice"><checkbox :value="item" :checked="form.requirements.currentCouriers.includes(item)" color="#3857f5" /><text>{{ item }}</text></label>
      </checkbox-group>
      <input v-if="form.requirements.currentCouriers.includes('其他')" class="input" v-model="form.requirements.currentCourierOther" maxlength="100" placeholder="请填写目前合作的其他快递" />
      <view class="sub-title">目前最头疼的问题 <text class="muted">可多选</text></view>
      <checkbox-group class="choices" @change="e => form.requirements.painPoints = e.detail.value">
        <label v-for="item in PAIN_POINTS" :key="item" class="choice"><checkbox :value="item" :checked="form.requirements.painPoints.includes(item)" color="#3857f5" /><text>{{ item }}</text></label>
      </checkbox-group>
      <input v-if="form.requirements.painPoints.includes('其他')" class="input" v-model="form.requirements.painPointOther" maxlength="100" placeholder="请填写其他头疼的问题" />
    </view>

    <!-- 3 客户意向与云仓需求（一次填写完成，无需二次填报） -->
    <view class="group">
      <view class="group-title"><text class="bar" />客户意向与云仓需求 <text class="muted">一次填完 · 选填</text></view>
      <view v-for="(f, idx) in QUOTE_FIELDS" :key="f.key">
        <view class="sub-title" :class="{ 'first-sub': idx === 0 }">
          {{ f.label }}
          <text v-if="f.type === 'single'" class="muted">单选</text>
          <text v-else-if="f.type === 'multi'" class="muted">可多选</text>
          <text v-if="f.type === 'single' && quoteForm[f.key]" class="clear-choice" @click="quoteForm[f.key] = ''">清除</text>
        </view>
        <view v-if="f.hint" class="hint-line">{{ f.hint }}</view>
        <checkbox-group v-if="f.type === 'multi'" class="choices" @change="changeQuoteMulti(f.key, $event.detail.value)">
          <label v-for="opt in f.options" :key="opt.value" class="choice">
            <checkbox :value="opt.value" :checked="quoteForm[f.key].includes(opt.value)" color="#3857f5" /><text>{{ opt.label }}</text>
          </label>
        </checkbox-group>
        <radio-group v-else-if="f.type === 'single'" class="choices" @change="quoteForm[f.key] = $event.detail.value">
          <label v-for="opt in f.options" :key="opt.value" class="choice">
            <radio :value="opt.value" :checked="quoteForm[f.key] === opt.value" color="#3857f5" /><text>{{ opt.label }}</text>
          </label>
        </radio-group>
        <input v-if="f.other && quoteForm[f.key].includes('其他')" class="input" v-model="quoteForm[f.other]" maxlength="100" :placeholder="'请补充其他' + f.label" />
        <input v-if="f.key === 'weightRanges' && quoteForm.weightRanges.includes('>3')" class="input" v-model="quoteForm.heavyWeightKg" type="digit" placeholder="超过 3 kg 时通常几 kg（选填）" />
      </view>
    </view>

    <slot />
    <button class="btn" :loading="loading" :disabled="loading || disabled" @click="submit">{{ submitLabel }}</button>
  </view>
</template>
<script setup>
import { reactive } from 'vue'
import { WAREHOUSE_MODES, PAIN_POINTS, COURIERS, referralPayload, exclusiveNone } from '@/utils/referral-intake.mjs'
import { QUOTE_FIELDS, newQuoteForm, optionalQuotePayload } from '@/utils/quote-intake.mjs'
const props = defineProps({ form: { type: Object, required: true }, loading: Boolean, disabled: Boolean, submitLabel: { type: String, default: '提交推荐' } })
const emit = defineEmits(['submit'])
const quoteForm = reactive(newQuoteForm())
const clearRange = key => { props.form.requirements[key] = '' }
function changeQuoteMulti(key, selected) {
  quoteForm[key] = key === 'couriers' ? exclusiveNone(quoteForm[key], selected) : selected
}
function submit() {
  if (props.loading || props.disabled) return
  try {
    const quote = optionalQuotePayload(quoteForm)
    // 将公共需求字段同步回写至 requirements，确保一次提交即可在报备详情和报价评估中完整回显
    if (quote) {
      const req = props.form.requirements
      if (quote.salesPlatforms?.length) req.salesPlatforms = [...quote.salesPlatforms]
      if (quote.salesPlatformOther) req.salesPlatformOther = quote.salesPlatformOther
      if (quote.productCategories?.length) req.productCategories = [...quote.productCategories]
      if (quote.productCategoryOther) req.productCategoryOther = quote.productCategoryOther
      if (quote.skuCount) req.skuCount = quote.skuCount
      if (quote.dailyOrders) req.dailyOrders = quote.dailyOrders
      if (quote.couriers?.length) req.couriers = [...quote.couriers]
      if (quote.courierOther) req.courierOther = quote.courierOther
    }
    const payload = referralPayload(props.form)
    if (quote) payload.quoteRequirements = quote
    emit('submit', payload)
  } catch (e) { uni.showToast({ title: e.message, icon: 'none' }) }
}
</script>
<style scoped>
.group{margin-top:36rpx;padding-top:32rpx;border-top:1rpx solid var(--park-line)}.group.first{margin-top:24rpx;padding-top:0;border-top:0}
.group-title{display:flex;align-items:center;font-size:36rpx;font-weight:700;margin-bottom:12rpx}.group-title .muted{font-weight:400;font-size:24rpx;margin-left:12rpx}
.bar{width:8rpx;height:30rpx;margin-right:14rpx;border-radius:4rpx;background:var(--park-blue)}
.sub-title{font-size:31rpx;font-weight:600;margin:30rpx 0 16rpx}.sub-title .muted{font-weight:400;font-size:24rpx;margin-left:12rpx}.sub-title.first-sub{margin-top:12rpx}
.hint-line{font-size:24rpx;color:var(--park-muted);margin:-6rpx 0 12rpx}
.clear-choice{float:right;padding:0 12rpx;color:var(--park-blue);font-size:22rpx;font-weight:400;line-height:40rpx}
.choices{display:flex;flex-wrap:wrap;gap:20rpx 28rpx}.choice{display:flex;align-items:center;gap:8rpx;min-height:60rpx}.choice checkbox,.choice radio{transform:scale(.82);transform-origin:left center;width:42rpx}
</style>
