<script setup lang="ts">
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import { sendSmsCode } from '@/api/auth'
import { buyerAuthErrorMessage, resolveBuyerRedirect } from '@/utils/auth'
import type { ApiRequestError } from '@/api/http'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const PHONE_PATTERN = /^1[3-9]\d{9}$/

const formRef = ref<FormInstance>()
const form = reactive({
  phone: '',
  code: '',
})
const submitting = ref(false)
const sending = ref(false)
const countdown = ref(0)
const mockCode = ref('')
const serverError = ref('')
const serverErrors = reactive({
  phone: '',
  code: '',
})
let timer: ReturnType<typeof setInterval> | null = null

const rules: FormRules = {
  phone: [
    {
      validator: (_rule, value, callback) => {
        if (typeof value !== 'string' || !value.trim()) {
          callback(new Error('请输入手机号'))
          return
        }
        if (!PHONE_PATTERN.test(value.trim())) {
          callback(new Error('请输入正确的 11 位手机号'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  code: [
    {
      validator: (_rule, value, callback) => {
        if (typeof value !== 'string' || !value.trim()) {
          callback(new Error('请输入 6 位验证码'))
          return
        }
        if (!/^\d{6}$/.test(value.trim())) {
          callback(new Error('验证码为 6 位数字'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

const sendButtonText = computed(() => (countdown.value > 0 ? `${countdown.value} 秒后重发` : '获取验证码'))

watch(
  () => form.phone,
  () => {
    serverErrors.phone = ''
    serverError.value = ''
  },
)

watch(
  () => form.code,
  () => {
    serverErrors.code = ''
    serverError.value = ''
  },
)

function startCountdown(seconds: number) {
  if (timer) {
    clearInterval(timer)
  }
  countdown.value = seconds
  timer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      countdown.value = 0
      if (timer) {
        clearInterval(timer)
        timer = null
      }
    }
  }, 1000)
}

onUnmounted(() => {
  if (timer) {
    clearInterval(timer)
  }
})

async function handleSendCode() {
  if (sending.value || countdown.value > 0) {
    return
  }
  const phone = form.phone.trim()
  if (!PHONE_PATTERN.test(phone)) {
    serverErrors.phone = '请输入正确的 11 位手机号'
    return
  }
  sending.value = true
  serverErrors.phone = ''
  serverError.value = ''
  try {
    const resp = await sendSmsCode(phone)
    mockCode.value = resp.mockCode ?? ''
    startCountdown(60)
    ElMessage.success('验证码已发送')
  } catch (error) {
    const apiError = error as ApiRequestError
    if (apiError.fieldErrors?.phone) {
      serverErrors.phone = apiError.fieldErrors.phone
    } else {
      serverError.value = buyerAuthErrorMessage(apiError)
      if (apiError.code === 'SMS_CODE_RATE_LIMITED') {
        startCountdown(60)
      }
    }
  } finally {
    sending.value = false
  }
}

async function handleSubmit() {
  if (submitting.value) {
    return
  }
  const instance = formRef.value
  if (instance) {
    const valid = await instance.validate().catch(() => false)
    if (!valid) {
      return
    }
  }
  submitting.value = true
  serverError.value = ''
  serverErrors.phone = ''
  serverErrors.code = ''
  try {
    await auth.loginWithPhone({ phone: form.phone.trim(), code: form.code.trim() })
    ElMessage.success('登录成功')
    await router.replace(resolveBuyerRedirect(route.query.redirect))
  } catch (error) {
    const apiError = error as ApiRequestError
    serverError.value = buyerAuthErrorMessage(apiError)
    if (apiError.fieldErrors?.phone) {
      serverErrors.phone = apiError.fieldErrors.phone
    }
    if (apiError.fieldErrors?.code) {
      serverErrors.code = apiError.fieldErrors.code
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card">
      <h1 class="auth-card__title">买家登录</h1>
      <p class="auth-card__subtitle">手机号验证码登录，登录后可下单、查看订单与申请退款</p>

      <el-alert
        v-if="mockCode"
        class="auth-card__alert"
        type="info"
        :closable="false"
        show-icon
        :title="`开发环境验证码：${mockCode}（mock 模式）`"
        data-testid="buyer-login-mock-code"
      />
      <el-alert
        v-if="serverError"
        class="auth-card__alert"
        type="error"
        :closable="false"
        show-icon
        :title="serverError"
        data-testid="buyer-login-error"
      />

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="手机号" prop="phone" :error="serverErrors.phone || undefined">
          <el-input
            v-model="form.phone"
            maxlength="11"
            placeholder="请输入 11 位手机号"
            size="large"
            autocomplete="tel"
            data-testid="buyer-login-phone"
          />
        </el-form-item>
        <el-form-item label="验证码" prop="code" :error="serverErrors.code || undefined">
          <div class="buyer-code-row">
            <el-input
              v-model="form.code"
              maxlength="6"
              placeholder="请输入 6 位验证码"
              size="large"
              autocomplete="one-time-code"
              data-testid="buyer-login-code"
              @keyup.enter="handleSubmit"
            />
            <el-button
              size="large"
              :loading="sending"
              :disabled="sending || countdown > 0"
              data-testid="buyer-login-send-code"
              @click="handleSendCode"
            >
              {{ sendButtonText }}
            </el-button>
          </div>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            size="large"
            class="buyer-submit-btn"
            :loading="submitting"
            data-testid="buyer-login-submit"
            @click="handleSubmit"
          >
            登录
          </el-button>
        </el-form-item>
      </el-form>

      <div class="auth-card__footer">
        <router-link :to="{ name: 'buyer-home' }">返回首页</router-link>
        <span class="muted"> · </span>
        <router-link :to="{ name: 'login' }">运营后台登录</router-link>
      </div>
    </div>
  </div>
</template>
