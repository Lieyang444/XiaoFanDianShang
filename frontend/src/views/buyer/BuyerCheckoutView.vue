<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createAddress, createOrder, fetchAddresses, fetchProductDetail } from '@/api/buyer'
import { formatPrice } from '@/utils/format'
import type { ApiRequestError } from '@/api/http'
import type { BuyerProductDetail, UserAddress } from '@/types'

const PHONE_PATTERN = /^1[3-9]\d{9}$/

const route = useRoute()
const router = useRouter()

const product = ref<BuyerProductDetail | null>(null)
const addresses = ref<UserAddress[]>([])
const selectedAddressId = ref<number | undefined>(undefined)
const loading = ref(false)
const errorMessage = ref('')
const notFound = ref(false)

const form = reactive({
  quantity: 1,
  contactPhone: '',
  remark: '',
})
const fieldErrors = reactive<Record<string, string>>({})
const submitting = ref(false)

const showAddressForm = ref(false)
const savingAddress = ref(false)
const addressErrors = reactive<Record<string, string>>({})
const addressForm = reactive({
  receiverName: '',
  phone: '',
  region: '',
  detailAddress: '',
  isDefault: true,
})

const maxQuantity = computed(() => Math.max(1, Math.min(product.value?.stock ?? 1, 99)))
const totalAmountCents = computed(() => (product.value ? product.value.priceCents * form.quantity : 0))

function selectDefaultAddress(list: UserAddress[]) {
  const selected = list.find((item) => item.id === selectedAddressId.value)
  if (selected) {
    return
  }
  const defaultAddr = list.find((item) => item.isDefault === 1) ?? list[0]
  selectedAddressId.value = defaultAddr?.id
}

async function loadData() {
  const raw = route.query.productId
  const productId = Number(Array.isArray(raw) ? raw[0] : raw)
  if (!Number.isInteger(productId) || productId <= 0) {
    errorMessage.value = '缺少商品信息，请从商品详情页进入'
    return
  }
  loading.value = true
  errorMessage.value = ''
  notFound.value = false
  try {
    const [detailResp, addressList] = await Promise.all([fetchProductDetail(productId), fetchAddresses()])
    product.value = detailResp.product
    addresses.value = addressList
    selectDefaultAddress(addressList)
    if (detailResp.product.soldOut) {
      errorMessage.value = '该商品已售罄，暂时无法购买'
    }
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.status === 404) {
      notFound.value = true
    } else {
      errorMessage.value = apiError.message || '加载结算信息失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

function openAddressForm() {
  Object.assign(addressForm, {
    receiverName: '',
    phone: '',
    region: '',
    detailAddress: '',
    isDefault: addresses.value.length === 0,
  })
  Object.keys(addressErrors).forEach((key) => delete addressErrors[key])
  showAddressForm.value = true
}

function validateAddressForm(): boolean {
  Object.keys(addressErrors).forEach((key) => delete addressErrors[key])
  if (!addressForm.receiverName.trim()) addressErrors.receiverName = '请输入收货人姓名'
  if (!PHONE_PATTERN.test(addressForm.phone.trim())) addressErrors.phone = '请输入正确的 11 位手机号'
  if (!addressForm.region.trim()) addressErrors.region = '请输入省市区'
  if (!addressForm.detailAddress.trim()) addressErrors.detailAddress = '请输入详细地址'
  return Object.keys(addressErrors).length === 0
}

async function handleSaveAddress() {
  if (savingAddress.value || !validateAddressForm()) {
    return
  }
  savingAddress.value = true
  try {
    const before = new Set(addresses.value.map((item) => item.id))
    const updated = await createAddress({
      receiverName: addressForm.receiverName.trim(),
      phone: addressForm.phone.trim(),
      region: addressForm.region.trim(),
      detailAddress: addressForm.detailAddress.trim(),
      isDefault: addressForm.isDefault,
    })
    addresses.value = updated
    const created = updated.find((item) => !before.has(item.id)) ?? updated.find((item) => item.isDefault === 1)
    if (created) {
      selectedAddressId.value = created.id
    }
    showAddressForm.value = false
    ElMessage.success('地址已保存')
  } catch (error) {
    const apiError = error as ApiRequestError
    const fields = apiError.fieldErrors ?? {}
    Object.keys(addressErrors).forEach((key) => delete addressErrors[key])
    Object.assign(addressErrors, fields)
    if (Object.keys(fields).length === 0) {
      addressErrors._request = apiError.message || '保存地址失败，请稍后重试'
    }
  } finally {
    savingAddress.value = false
  }
}

async function handleSubmit() {
  if (submitting.value || !product.value) {
    return
  }
  Object.keys(fieldErrors).forEach((key) => delete fieldErrors[key])
  if (!selectedAddressId.value) {
    errorMessage.value = '请选择收货地址'
    return
  }
  if (!PHONE_PATTERN.test(form.contactPhone.trim())) {
    fieldErrors.contactPhone = '请输入正确的 11 位手机号'
    return
  }
  if (!Number.isInteger(form.quantity) || form.quantity < 1 || form.quantity > maxQuantity.value) {
    fieldErrors.quantity = `购买数量需为 1-${maxQuantity.value}`
    return
  }
  if (form.remark.length > 255) {
    fieldErrors.remark = '备注不能超过 255 个字符'
    return
  }
  submitting.value = true
  errorMessage.value = ''
  try {
    const order = await createOrder({
      addressId: selectedAddressId.value,
      productId: product.value.id,
      quantity: form.quantity,
      contactPhone: form.contactPhone.trim(),
      remark: form.remark.trim() || null,
    })
    ElMessage.success('下单成功，请尽快完成支付')
    await router.push({ name: 'buyer-pay', params: { orderNo: order.orderNo } })
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.fieldErrors && Object.keys(apiError.fieldErrors).length > 0) {
      Object.assign(fieldErrors, apiError.fieldErrors)
    }
    errorMessage.value = apiError.message || '下单失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void loadData()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">确认订单</h1>
      <router-link :to="{ name: 'buyer-home' }" class="muted">← 返回首页</router-link>
    </div>

    <div v-loading="loading">
      <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false" show-icon class="buyer-alert" data-testid="buyer-checkout-error" />

      <div v-if="notFound" class="tb-card buyer-empty-card">
        <el-empty description="商品不存在或已下架" />
        <el-button type="primary" @click="router.push({ name: 'buyer-home' })">返回首页</el-button>
      </div>

      <template v-else-if="product">
        <div class="tb-card buyer-section">
          <h2 class="buyer-section-title">收货地址</h2>
          <el-empty v-if="addresses.length === 0" description="暂无收货地址，请先新增" data-testid="buyer-address-empty" />
          <div v-else class="address-list">
            <div
              v-for="item in addresses"
              :key="item.id"
              class="address-item"
              :class="{ 'address-item--active': selectedAddressId === item.id }"
              :data-testid="`buyer-address-radio-${item.id}`"
              @click="selectedAddressId = item.id"
            >
              <el-radio :model-value="selectedAddressId" :value="item.id" @change="selectedAddressId = item.id">
                <span class="address-item__name">{{ item.receiverName }}</span>
                <span class="muted">{{ item.phone }}</span>
                <el-tag v-if="item.isDefault === 1" size="small" type="danger" effect="plain">默认</el-tag>
              </el-radio>
              <div class="address-item__detail muted">{{ item.region }} {{ item.detailAddress }}</div>
            </div>
          </div>
          <el-button text type="primary" data-testid="buyer-address-add" @click="openAddressForm">
            + 新增地址
          </el-button>

          <div v-if="showAddressForm" class="address-form">
            <el-form label-position="top">
              <el-form-item label="收货人" :error="addressErrors.receiverName || undefined">
                <el-input v-model="addressForm.receiverName" maxlength="32" placeholder="请输入收货人姓名" data-testid="buyer-address-name" />
              </el-form-item>
              <el-form-item label="手机号" :error="addressErrors.phone || undefined">
                <el-input v-model="addressForm.phone" maxlength="11" placeholder="请输入 11 位手机号" data-testid="buyer-address-phone" />
              </el-form-item>
              <el-form-item label="省市区" :error="addressErrors.region || undefined">
                <el-input v-model="addressForm.region" maxlength="64" placeholder="例如：浙江省 杭州市 西湖区" data-testid="buyer-address-region" />
              </el-form-item>
              <el-form-item label="详细地址" :error="addressErrors.detailAddress || undefined">
                <el-input v-model="addressForm.detailAddress" maxlength="128" placeholder="例如：文三路 100 号" data-testid="buyer-address-detail" />
              </el-form-item>
              <el-form-item>
                <el-checkbox v-model="addressForm.isDefault">设为默认地址</el-checkbox>
              </el-form-item>
              <el-alert v-if="addressErrors._request" :title="addressErrors._request" type="error" :closable="false" show-icon />
              <div class="address-form__actions">
                <el-button :loading="savingAddress" type="primary" data-testid="buyer-address-form-submit" @click="handleSaveAddress">
                  保存地址
                </el-button>
                <el-button @click="showAddressForm = false">取消</el-button>
              </div>
            </el-form>
          </div>
        </div>

        <div class="tb-card buyer-section">
          <h2 class="buyer-section-title">商品信息</h2>
          <div class="checkout-product">
            <img :src="product.coverUrl" :alt="product.title" class="checkout-product__img" />
            <div>
              <div class="checkout-product__title">{{ product.title }}</div>
              <div class="muted">{{ product.subtitle }}</div>
              <div class="tb-price amount">{{ formatPrice(product.priceCents) }}</div>
              <div class="muted">库存：{{ product.soldOut ? '已售罄' : product.stock }}</div>
            </div>
          </div>
          <el-form label-position="top" class="checkout-form">
            <el-form-item label="购买数量" :error="fieldErrors.quantity || undefined">
              <el-input-number
                v-model="form.quantity"
                :min="1"
                :max="maxQuantity"
                :precision="0"
                data-testid="buyer-checkout-qty"
              />
            </el-form-item>
            <el-form-item label="履约联系电话" :error="fieldErrors.contactPhone || undefined">
              <el-input
                v-model="form.contactPhone"
                maxlength="11"
                placeholder="请输入 11 位手机号"
                data-testid="buyer-checkout-phone"
              />
            </el-form-item>
            <el-form-item label="备注（选填）" :error="fieldErrors.remark || undefined">
              <el-input
                v-model="form.remark"
                type="textarea"
                :rows="2"
                maxlength="255"
                show-word-limit
                placeholder="例如：尽快发货"
                data-testid="buyer-checkout-remark"
              />
            </el-form-item>
          </el-form>
          <div class="checkout-total">
            <span>合计：</span>
            <span class="tb-price amount">{{ formatPrice(totalAmountCents) }}</span>
          </div>
          <el-button
            type="primary"
            size="large"
            :loading="submitting"
            :disabled="product.soldOut"
            data-testid="buyer-checkout-submit"
            @click="handleSubmit"
          >
            提交订单
          </el-button>
        </div>
      </template>
    </div>
  </div>
</template>
