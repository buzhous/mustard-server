<template>
  <div>
    <BasicTable @register="registerTable" :rowSelection="rowSelection">
      <template #tableTitle>
        <a-button type="primary" pre-icon="ant-design:plus-outlined" @click="openModal(true, {})">新增敏感词</a-button>
        <a-button pre-icon="ant-design:sync-outlined" class="refresh-btn" @click="handleRefreshCache">刷新缓存</a-button>
        <a-dropdown v-if="selectedRowKeys.length > 0">
          <template #overlay>
            <a-menu>
              <a-menu-item key="1" @click="batchHandleDelete">
                <Icon icon="ant-design:delete-outlined"></Icon>
                批量删除
              </a-menu-item>
            </a-menu>
          </template>
          <a-button class="batch-btn">
            批量操作
            <Icon icon="mdi:chevron-down"></Icon>
          </a-button>
        </a-dropdown>
      </template>
      <template #action="{ record }">
        <TableAction :actions="getActions(record)" />
      </template>
    </BasicTable>

    <a-modal
      v-model:open="editVisible"
      :title="editForm.id ? '编辑敏感词' : '新增敏感词'"
      :confirm-loading="editLoading"
      @ok="handleSave"
    >
      <a-form layout="vertical">
        <a-form-item label="敏感词" required>
          <a-input v-model:value="editForm.word" placeholder="命中该词的丢弃物品需人工审核" allow-clear :maxlength="64" />
        </a-form-item>
        <a-form-item label="类别">
          <a-select v-model:value="editForm.category" :options="WORD_CATEGORY_OPTIONS" allow-clear placeholder="选择类别" />
        </a-form-item>
        <a-form-item label="状态">
          <a-radio-group v-model:value="editForm.status">
            <a-radio :value="1">启用</a-radio>
            <a-radio :value="0">停用</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="备注">
          <a-textarea v-model:value="editForm.remark" placeholder="选填" :rows="2" :maxlength="500" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script lang="ts" name="sensitive-word" setup>
  import { reactive, ref } from 'vue';
  import { BasicTable, TableAction } from '/@/components/Table';
  import { useListPage } from '/@/hooks/system/useListPage';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { list, add, edit, deleteWord, deleteBatch, refreshCache } from '/@/api/sensitive/sensitiveWordApi';
  import { columns, searchFormSchema, WORD_CATEGORY_OPTIONS } from './data';

  const { createMessage, createConfirm } = useMessage();

  // 列表页面公共参数、方法
  const { tableContext } = useListPage({
    designScope: 'sensitive-word-template',
    tableProps: {
      title: '敏感词列表',
      api: list,
      columns: columns,
      actionColumn: {
        width: 120,
      },
      formConfig: {
        labelWidth: 80,
        schemas: searchFormSchema,
      },
    },
  });

  const [registerTable, { reload }, { rowSelection, selectedRowKeys }] = tableContext;

  const editVisible = ref(false);
  const editLoading = ref(false);
  const editForm = reactive<Recordable>({ id: '', word: '', category: undefined, status: 1, remark: '' });

  /**
   * 操作列定义
   */
  function getActions(record) {
    return [
      {
        label: '编辑',
        onClick: () => openModal(false, record),
      },
      {
        label: '删除',
        popConfirm: {
          title: '是否确认删除该敏感词',
          confirm: handleDelete.bind(null, record),
        },
      },
    ];
  }

  /**
   * 打开新增/编辑弹窗
   */
  function openModal(isCreate, record) {
    editForm.id = isCreate ? '' : record.id;
    editForm.word = isCreate ? '' : record.word;
    editForm.category = isCreate ? undefined : record.category;
    editForm.status = isCreate ? 1 : record.status;
    editForm.remark = isCreate ? '' : record.remark;
    editVisible.value = true;
  }

  /**
   * 保存（新增/编辑）
   */
  async function handleSave() {
    if (!editForm.word.trim()) {
      createMessage.warning('请填写敏感词');
      return;
    }
    editLoading.value = true;
    try {
      const payload = { ...editForm, word: editForm.word.trim() };
      const res = editForm.id ? await edit(payload) : await add(payload);
      createMessage.success(res?.message || '保存成功');
      editVisible.value = false;
      reload();
    } finally {
      editLoading.value = false;
    }
  }

  /**
   * 单条删除
   */
  async function handleDelete(record) {
    await deleteWord({ id: record.id }, reload);
  }

  /**
   * 批量删除
   */
  async function batchHandleDelete() {
    createConfirm({
      iconType: 'warning',
      title: '确认删除',
      content: '是否删除选中的敏感词？',
      okText: '确认',
      cancelText: '取消',
      onOk: async () => {
        await deleteBatch({ ids: selectedRowKeys.value }, () => {
          selectedRowKeys.value = [];
          reload();
        });
      },
    });
  }

  /**
   * 手动刷新词库缓存（新增/编辑/删除接口后端已自动刷新，此处用于手动兜底）
   */
  async function handleRefreshCache() {
    const res = await refreshCache();
    createMessage.success(res?.message || '词库缓存已刷新');
  }
</script>

<style lang="less" scoped>
  .refresh-btn {
    margin-left: 8px;
  }

  .batch-btn {
    margin-left: 8px;
  }
</style>
