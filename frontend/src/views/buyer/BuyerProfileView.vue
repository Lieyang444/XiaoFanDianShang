<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createAddress, deleteAddress, fetchAddresses, updateAddress, updateProfile } from '@/api/buyer'
import { useAuthStore } from '@/store/auth'
import type { ApiRequestError } from '@/api/http'
import type { UserAddress } from '@/types'

const PHONE_PATTERN = /^1[3-9]\d{9}$/

const auth = useAuthStore()

const profileForm = reactive({ nickname: '', phone: '' })
const profileErrors = reactive<Record<string, string>>({})
const profileError = ref('')
const savingProfile = ref(false)

const addresses = ref<UserAddress[]>([])
const loadingAddresses = ref(false)
const addressError = ref('')

const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const savingAddress = ref(false)
const addressForm = reactive({
  receiverName: '',
  phone: '',
  region: '',
  detailAddress: '',
  isDefault: false,
})
const addressFormErrors = reactive<Record<string, string>>({})

function syncProfileForm() {
  profileForm.nickname = auth.user?.nickname ?? ''
  profileForm.phone = ''
}

async function handleSaveProfile() {
  if (savingProfile.value) {
    return
  }
  Object.keys(profileErrors).forEach((key) => delete profileErrors[key])
  profileError.value = ''
  const nickname = profileForm.nickname.trim()
  const phone = profileForm.phone.trim()
  if (!nickname || nickname.length > 32) {
    profileErrors.nickname = '昵称长度需为 1-32 个字符'
    return
  }
  if (phone && !PHONE_PATTERN.test(phone)) {
    profileErrors.phone = '请输入正确的 11 位手机号'
    return
  }
  savingProfile.value = true
  try {
    const payload: { nickname: string; phone?: string } = { nickname }
    if (phone) {
      payload.phone = phone
    }
    const updated = await updateProfile(payload)
    auth.setUser(updated)
    profileForm.phone = ''
    ElMessage.success('资料已保存')
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.fieldErrors && Object.keys(apiError.fieldErrors).length > 0) {
      Object.assign(profileErrors, apiError.fieldErrors)
    }
    profileError.value = apiError.message || '保存资料失败，请稍后重试'
  } finally {
    savingProfile.value = false
  }
}

async function loadAddresses() {
  loadingAddresses.value = true
  addressError.value = ''
  try {
    addresses.value = await fetchAddresses()
  } catch (error) {
    addressError.value = (error as ApiRequestError).message || '地址加载失败，请稍后重试'
  } finally {
    loadingAddresses.value = false
  }
}

function openCreateDialog() {
  editingId.value = null
  Object.assign(addressForm, {
    receiverName: '',
    phone: '',
    region: '',
    detailAddress: '',
    isDefault: addresses.value.length === 0,
  })
  Object.keys(addressFormErrors).forEach((key) => delete addressFormErrors[key])
  dialogVisible.value = true
}

function openEditDialog(address: UserAddress) {
  editingId.value = address.id
  Object.assign(addressForm, {
    receiverName: address.receiverName,
    phone: address.phone,
    region: address.region,
    detailAddress: address.detailAddress,
    isDefault: address.isDefault === 1,
  })
  Object.keys(addressFormErrors).forEach((key) => delete addressFormErrors[key])
  dialogVisible.value = true
}

function validateAddressForm(): boolean {
  Object.keys(addressFormErrors).forEach((key) => delete addressFormErrors[key])
  if (!addressForm.receiverName.trim()) addressFormErrors.receiverName = '请输入收货人姓名'
  if (!PHONE_PATTERN.test(addressForm.phone.trim())) addressFormErrors.phone = '请输入正确的 11 位手机号'
  if (!addressForm.region.trim()) addressFormErrors.region = '请输入省市区'
  if (!addressForm.detailAddress.trim()) addressFormErrors.detailAddress = '请输入详细地址'
  return Object.keys(addressFormErrors).length === 0
}

async function handleSaveAddress() {
  if (savingAddress.value || !validateAddressForm()) {
    return
  }
  savingAddress.value = true
  const payload = {
    receiverName: addressForm.receiverName.trim(),
    phone: addressForm.phone.trim(),
    region: addressForm.region.trim(),
    detailAddress: addressForm.detailAddress.trim(),
    isDefault: addressForm.isDefault,
  }
  try {
    addresses.value =
      editingId.value === null ? await createAddress(payload) : await updateAddress(editingId.value, payload)
    dialogVisible.value = false
    ElMessage.success(editingId.value === null ? '地址已新增' : '地址已更新')
  } catch (error) {
    const apiError = error as ApiRequestError
    const fields = apiError.fieldErrors ?? {}
    Object.keys(addressFormErrors).forEach((key) => delete addressFormErrors[key])
    Object.assign(addressFormErrors, fields)
    if (Object.keys(fields).length === 0) {
      addressFormErrors._request = apiError.message || '保存地址失败，请稍后重试'
    }
  } finally {
    savingAddress.value = false
  }
}

async function handleSetDefault(address: UserAddress) {
  try {
    addresses.value = await updateAddress(address.id, {
      receiverName: address.receiverName,
      phone: address.phone,
      region: address.region,
      detailAddress: address.detailAddress,
      isDefault: true,
    })
    ElMessage.success('已设为默认地址')
  } catch (error) {
    addressError.value = (error as ApiRequestError).message || '设置默认地址失败，请稍后重试'
  }
}

async function handleDeleteAddress(address: UserAddress) {
  try {
    await ElMessageBox.confirm(`确认删除地址「${address.receiverName} ${address.detailAddress}」吗？`, '删除地址', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    addresses.value = await deleteAddress(address.id)
    ElMessage.success('地址已删除')
  } catch (error) {
    addressError.value = (error as ApiRequestError).message || '删除地址失败，请稍后重试'
  }
}

onMounted(() => {
  syncProfileForm()
  void loadAddresses()
})
</script>

<template>
  <div class="buyer-container">
    <div class="page-header">
      <h1 class="page-title">个人中心</h1>
    </div>

    <div class="tb-card buyer-section">
      <h2 class="buyer-section-title">基本资料</h2>
      <div class="profile-summary">
        <span class="muted">当前昵称：</span>
        <span data-testid="buyer-profile-name-display">{{ auth.user?.nickname || '—' }}</span>
        <span class="muted">绑定手机号：</span>
        <span data-testid="buyer-profile-phone-display">{{ auth.user?.phone || '未绑定' }}</span>
      </div>
      <el-alert v-if="profileError" :title="profileError" type="error" :closable="false" show-icon class="buyer-alert" />
      <el-form label-position="top" class="profile-form">
        <el-form-item label="昵称" :error="profileErrors.nickname || undefined">
          <el-input
            v-model="profileForm.nickname"
            maxlength="32"
            placeholder="请输入 1-32 个字符的昵称"
            data-testid="buyer-profile-nickname"
          />
        </el-form-item>
        <el-form-item label="修改手机号（不修改请留空）" :error="profileErrors.phone || undefined">
          <el-input
            v-model="profileForm.phone"
            maxlength="11"
            placeholder="请输入新的 11 位手机号"
            data-testid="buyer-profile-phone"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="savingProfile" data-testid="buyer-profile-save" @click="handleSaveProfile">
            保存资料
          </el-button>
        </el-form-item>
      </el-form>
    </div>

    <div class="tb-card buyer-section">
      <div class="page-header buyer-section__header">
        <h2 class="buyer-section-title">收货地址</h2>
        <el-button type="primary" data-testid="buyer-address-add" @click="openCreateDialog">新增地址</el-button>
      </div>
      <el-alert v-if="addressError" :title="addressError" type="error" :closable="false" show-icon class="buyer-alert" />
      <div v-loading="loadingAddresses">
        <el-empty v-if="!loadingAddresses && addresses.length === 0" description="暂无收货地址" data-testid="buyer-address-empty" />
        <div v-else class="address-list">
          <div v-for="item in addresses" :key="item.id" class="address-item" :data-testid="`buyer-address-card-${item.id}`">
            <div class="address-item__main">
              <div>
                <span class="address-item__name">{{ item.receiverName }}</span>
                <span class="muted">{{ item.phone }}</span>
                <el-tag v-if="item.isDefault === 1" size="small" type="danger" effect="plain">默认</el-tag>
              </div>
              <div class="address-item__detail muted">{{ item.region }} {{ item.detailAddress }}</div>
            </div>
            <div class="address-item__actions">
              <el-button
                v-if="item.isDefault !== 1"
                text
                type="primary"
                size="small"
                :data-testid="`buyer-address-default-${item.id}`"
                @click="handleSetDefault(item)"
              >
                设为默认
              </el-button>
              <el-button text size="small" :data-testid="`buyer-address-edit-${item.id}`" @click="openEditDialog(item)">
                编辑
              </el-button>
              <el-button text type="danger" size="small" :data-testid="`buyer-address-delete-${item.id}`" @click="handleDeleteAddress(item)">
                删除
              </el-button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <el-dialog v-model="dialogVisible" :title="editingId === null ? '新增地址' : '编辑地址'" width="min(460px, 92vw)" append-to-body data-testid="buyer-address-dialog">
      <el-form label-position="top">
        <el-form-item label="收货人" :error="addressFormErrors.receiverName || undefined">
          <el-input v-model="addressForm.receiverName" maxlength="32" placeholder="请输入收货人姓名" data-testid="buyer-address-name" />
        </el-form-item>
        <el-form-item label="手机号" :error="addressFormErrors.phone || undefined">
          <el-input v-model="addressForm.phone" maxlength="11" placeholder="请输入 11 位手机号" data-testid="buyer-address-phone" />
        </el-form-item>
        <el-form-item label="省市区" :error="addressFormErrors.region || undefined">
          <el-input v-model="addressForm.region" maxlength="64" placeholder="例如：浙江省 杭州市 西湖区" data-testid="buyer-address-region" />
        </el-form-item>
        <el-form-item label="详细地址" :error="addressFormErrors.detailAddress || undefined">
          <el-input v-model="addressForm.detailAddress" maxlength="128" placeholder="例如：文三路 100 号" data-testid="buyer-address-detail" />
        </el-form-item>
        <el-form-item>
          <el-checkbox v-model="addressForm.isDefault">设为默认地址</el-checkbox>
        </el-form-item>
        <el-alert v-if="addressFormErrors._request" :title="addressFormErrors._request" type="error" :closable="false" show-icon />
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingAddress" data-testid="buyer-address-submit" @click="handleSaveAddress">
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>
