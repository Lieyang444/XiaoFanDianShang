<script setup lang="ts">
import { computed } from 'vue'
import { MdEditor } from 'md-editor-v3'

const props = withDefaults(
  defineProps<{
    modelValue: string
    placeholder?: string
  }>(),
  { placeholder: '请输入 Markdown 正文……' },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void
}>()

const value = computed({
  get: () => props.modelValue,
  set: (next: string) => emit('update:modelValue', next),
})
</script>

<template>
  <MdEditor
    v-model="value"
    class="post-markdown-editor"
    language="zh-CN"
    preview-theme="github"
    :placeholder="placeholder"
  />
</template>

<style scoped>
.post-markdown-editor {
  height: 480px;
}
</style>
