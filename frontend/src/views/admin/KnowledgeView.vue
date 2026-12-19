<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElEmpty,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElOption,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  ElUpload,
  type UploadFile
} from 'element-plus'
import {
  approveKnowledge,
  archiveKnowledge,
  listKnowledgeDocuments,
  uploadKnowledge
} from '../../api/ai'
import { api } from '../../api/http'
import type { Department, KnowledgeDocument, KnowledgeStatus } from '../../types/ai'

const documents = ref<KnowledgeDocument[]>([])
const departments = ref<Department[]>([])
const departmentsUnavailable = ref(false)
const loading = ref(false)
const uploading = ref(false)
const actionLoading = ref<number | null>(null)
const errorMessage = ref('')
const indexErrors = ref<Record<number, string>>({})
const file = ref<File | null>(null)
const form = reactive({ title: '', departmentId: undefined as number | undefined })

const statusText: Record<KnowledgeStatus, string> = {
  DRAFT: '草稿',
  APPROVED: '已审核',
  ARCHIVED: '已归档'
}
const statusType = {
  DRAFT: 'info',
  APPROVED: 'success',
  ARCHIVED: 'warning'
} as const

async function loadDocuments() {
  loading.value = true
  try {
    documents.value = await listKnowledgeDocuments(true)
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '知识文档加载失败'
  } finally {
    loading.value = false
  }
}

const previewLoading = reactive(new Set<number>())
const previewFailed = reactive(new Set<number>())

async function loadPreview(row: KnowledgeDocument, expanded?: KnowledgeDocument[] | boolean) {
  if (expanded === false || (Array.isArray(expanded) && !expanded.includes(row))) return
  if (row.content != null || previewLoading.has(row.id)) return
  previewFailed.delete(row.id)
  previewLoading.add(row.id)
  try {
    const detail = await api<KnowledgeDocument>(`/admin/knowledge/${row.id}`)
    const current = documents.value.find(item => item.id === row.id)
    if (current) current.content = detail.content
  } catch {
    previewFailed.add(row.id)
  } finally {
    previewLoading.delete(row.id)
  }
}

function departmentName(id: number | null) {
  if (id === null) return '通用资料'
  return departments.value.find((department) => department.id === id)?.name ?? `科室 #${id}`
}

function handleFileChange(uploadFile: UploadFile) {
  const raw = uploadFile.raw
  if (!raw) return
  if (!/\.(md|txt)$/i.test(raw.name)) {
    ElMessage.error('仅支持 UTF-8 .md 或 .txt 文件')
    file.value = null
    return
  }
  file.value = raw
}

async function submitUpload() {
  if (!form.title.trim()) {
    ElMessage.warning('请输入资料标题')
    return
  }
  if (!file.value) {
    ElMessage.warning('请选择 Markdown 或文本文件')
    return
  }

  uploading.value = true
  errorMessage.value = ''
  try {
    const document = await uploadKnowledge(form.title.trim(), file.value, form.departmentId)
    documents.value = [document, ...documents.value]
    form.title = ''
    form.departmentId = undefined
    file.value = null
    ElMessage.success('资料已上传为草稿，请审核后建立索引')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '资料上传失败'
    ElMessage.error(errorMessage.value)
  } finally {
    uploading.value = false
  }
}

async function approve(document: KnowledgeDocument) {
  const previous = documents.value.find(item => item.sourceName === document.sourceName &&
    item.departmentId === document.departmentId && item.status === 'APPROVED')
  if (previous && !window.confirm(`审核后将归档${departmentName(document.departmentId)}的《${previous.title}》第 ${previous.version} 版，确认继续？`)) return
  actionLoading.value = document.id
  errorMessage.value = ''
  try {
    const approved = await approveKnowledge(document.id)
    documents.value = documents.value.map((item) => item.id === approved.id ? approved : item)
    await loadDocuments()
    delete indexErrors.value[document.id]
    ElMessage.success('资料已审核并完成索引')
  } catch (error) {
    const message = error instanceof Error ? error.message : '资料审核或索引失败'
    indexErrors.value[document.id] = message
    errorMessage.value = `《${document.title}》审核未完成：${message}`
    ElMessage.error(errorMessage.value)
    await loadDocuments()
    errorMessage.value = `《${document.title}》审核未完成：${message}`
  } finally {
    actionLoading.value = null
  }
}

async function archive(document: KnowledgeDocument) {
  actionLoading.value = document.id
  errorMessage.value = ''
  try {
    const archived = await archiveKnowledge(document.id)
    documents.value = documents.value.map((item) => item.id === archived.id ? archived : item)
    ElMessage.success('资料已归档')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '资料归档失败'
    ElMessage.error(errorMessage.value)
  } finally {
    actionLoading.value = null
  }
}

async function loadDepartments() {
  try {
    departments.value = await api<Department[]>('/departments')
    departmentsUnavailable.value = false
  } catch {
    departments.value = []
    departmentsUnavailable.value = true
  }
}

onMounted(() => {
  void loadDepartments()
  return loadDocuments()
})
</script>

<template>
  <section class="admin-page" aria-labelledby="knowledge-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">AI 知识管理</p>
        <h1 id="knowledge-title">知识库</h1>
        <p class="page-description">上传 Markdown/文本，审核并索引后可参与带来源的健康问答。</p>
      </div>
      <el-button :loading="loading" @click="loadDocuments">刷新列表</el-button>
    </header>

    <el-alert v-if="errorMessage" class="error-alert" :title="errorMessage" type="error" show-icon :closable="false" />
    <el-alert
      v-if="departmentsUnavailable"
      title="科室信息暂时不可用，仍可上传通用资料或继续管理文档。"
      type="warning"
      show-icon
      :closable="false"
    />

    <el-card shadow="never" class="admin-card">
      <template #header><strong>上传知识资料</strong></template>
      <el-form label-position="top" @submit.prevent="submitUpload">
        <div class="upload-grid">
          <el-form-item label="资料标题" required>
            <el-input v-model="form.title" name="title" maxlength="200" placeholder="请输入资料标题" />
          </el-form-item>
          <el-form-item label="所属科室（可选）">
            <el-select
              v-model="form.departmentId"
              clearable
              :disabled="departmentsUnavailable"
              :placeholder="departmentsUnavailable ? '科室不可用，将上传为通用资料' : '通用资料'"
              class="department-select"
            >
              <el-option v-for="department in departments" :key="department.id" :label="department.name" :value="department.id" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="Markdown 或文本文件" required>
          <el-upload
            :auto-upload="false"
            :limit="1"
            accept=".md,.txt,text/markdown,text/plain"
            :file-list="file ? [{ name: file.name }] : []"
            :on-change="handleFileChange"
            :on-remove="() => { file = null }"
          >
            <el-button>选择文件</el-button>
            <template #tip><span class="upload-tip">仅支持 UTF-8 .md / .txt；同一科室内同名文件按版本管理，审核新版本将替换旧版。</span></template>
          </el-upload>
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="uploading">上传为草稿</el-button>
      </el-form>
    </el-card>

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading"><strong>资料与索引状态</strong><span>共 {{ documents.length }} 份资料</span></div>
      </template>
      <el-table v-loading="loading" :data="documents" empty-text="暂无知识资料" stripe row-key="id" @expand-change="loadPreview">
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-button v-if="previewFailed.has(row.id)" @click="loadPreview(row as KnowledgeDocument)">正文加载失败，重试</el-button>
            <pre v-else class="document-preview">{{ row.content ?? '正在加载正文…' }}</pre>
          </template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="170" show-overflow-tooltip />
        <el-table-column prop="sourceName" label="文件" min-width="140" show-overflow-tooltip />
        <el-table-column prop="version" label="版本" width="75" />
        <el-table-column label="科室" min-width="120">
          <template #default="{ row }">{{ departmentName(row.departmentId) }}</template>
        </el-table-column>
        <el-table-column label="审核/索引状态" min-width="145">
          <template #default="{ row }">
            <el-tag disable-transitions :type="statusType[row.status as KnowledgeStatus]">
              {{ statusText[row.status as KnowledgeStatus] }}
            </el-tag>
            <p v-if="indexErrors[row.id]" class="index-error">索引错误：{{ indexErrors[row.id] }}</p>
          </template>
        </el-table-column>
        <el-table-column prop="uploadedBy" label="上传人" min-width="110" />
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'DRAFT'"
              type="primary"
              link
              :loading="actionLoading === row.id"
              @click="approve(row as KnowledgeDocument)"
            >审核并索引</el-button>
            <el-button
              v-if="row.status !== 'ARCHIVED'"
              type="warning"
              link
              :disabled="actionLoading !== null"
              @click="archive(row as KnowledgeDocument)"
            >归档</el-button>
            <span v-if="row.status === 'ARCHIVED'" class="muted">已归档</span>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && !documents.length" description="上传第一份知识资料" :image-size="70" />
    </el-card>
  </section>
</template>

<style scoped>
.admin-page { display: flex; flex-direction: column; gap: 18px; }
.page-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.eyebrow { margin: 0 0 6px; color: #1f6feb; font-size: 12px; font-weight: 600; letter-spacing: .08em; }
h1 { margin: 0; color: #172033; font-size: 24px; }
.page-description { margin: 8px 0 0; color: #667085; font-size: 14px; }
.error-alert { margin: 0; }
.admin-card { border-radius: 10px; }
.upload-grid { display: grid; grid-template-columns: minmax(240px, 1fr) minmax(240px, 1fr); gap: 16px; }
.department-select { width: 100%; }
.upload-tip { margin-left: 12px; color: #98a2b3; font-size: 12px; }
.card-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.card-heading span { color: #667085; font-size: 13px; }
.document-preview { max-height: 280px; overflow: auto; margin: 0; padding: 16px; border-radius: 8px; background: #f7f9fc; color: #25324a; font: inherit; line-height: 1.7; white-space: pre-wrap; overflow-wrap: anywhere; }
.index-error { margin: 6px 0 0; color: #d4380d; font-size: 12px; line-height: 1.5; }
.muted { color: #98a2b3; font-size: 12px; }
</style>
