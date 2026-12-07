<template>
  <div>
    <BasicTable @register="registerTable" :rowSelection="rowSelection">
      <template #tableTitle>
        <a-dropdown v-if="selectedRowKeys.length > 0">
          <template #overlay>
            <a-menu>
              <a-menu-item key="1" @click="batchHandleOffShelf">
                <Icon icon="ant-design:stop-outlined"></Icon>
                批量下架
              </a-menu-item>
              <a-menu-item key="2" @click="openAssignModal">
                <Icon icon="ant-design:user-add-outlined"></Icon>
                批量指定拾取用户
              </a-menu-item>
              <a-menu-item key="4" @click="batchAudit(true)">
                <Icon icon="ant-design:check-circle-outlined"></Icon>
                批量审核通过
              </a-menu-item>
              <a-menu-item key="5" @click="batchAudit(false)">
                <Icon icon="ant-design:close-circle-outlined"></Icon>
                批量审核拒绝
              </a-menu-item>
              <a-menu-item key="3" @click="batchHandleDelete">
                <Icon icon="ant-design:delete-outlined"></Icon>
                批量删除
              </a-menu-item>
            </a-menu>
          </template>
          <a-button>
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
      v-model:open="assignVisible"
      title="批量指定拾取用户"
      :confirm-loading="assignLoading"
      @ok="handleAssign"
    >
      <a-input v-model:value="assignKey" placeholder="输入手机号 / 用户名 / 用户Id" allow-clear />
      <p class="assign-tip">
        已选 {{ selectedRowKeys.length }} 件物品，指派后仅该用户在殷墟广场可见并拾取（仅"待拾取"状态的物品会被指派）。
      </p>
    </a-modal>
  </div>
</template>

<script lang="ts" name="ruins-admin" setup>
  import { ref } from 'vue';
  import { BasicTable, TableAction } from '/@/components/Table';
  import { useListPage } from '/@/hooks/system/useListPage';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { list, deleteRuins, deleteBatch, offShelfBatch, assignPickupBatch, auditBatch } from '/@/api/ruins/ruinsAdminApi';
  import { columns, searchFormSchema } from './data';

  const { createMessage, createConfirm } = useMessage();

  // 列表页面公共参数、方法
  const { tableContext } = useListPage({
    designScope: 'ruins-admin-template',
    tableProps: {
      title: '殷墟物品列表',
      api: list,
      columns: columns,
      actionColumn: {
        width: 150,
      },
      formConfig: {
        labelWidth: 90,
        schemas: searchFormSchema,
      },
    },
  });

  const [registerTable, { reload }, { rowSelection, selectedRowKeys }] = tableContext;

  const assignVisible = ref(false);
  const assignLoading = ref(false);
  const assignKey = ref('');

  /**
   * 操作列定义
   * @param record
   */
  function getActions(record) {
    const actions = [
      {
        label: '删除',
        popConfirm: {
          title: '是否确认删除',
          confirm: handleDelete.bind(null, record),
        },
      },
    ];
    // 待拾取（status=0）：可撤回（撤回后广场隐藏、不可拾取，与批量下架同口径）
    if (record.status === 0) {
      actions.unshift({
        label: '撤回',
        popConfirm: {
          title: '确认撤回？撤回后物品从殷墟广场隐藏且不可拾取',
          confirm: handleOffShelf.bind(null, record),
        },
      });
    }
    // 命中敏感词转人工审核(audit_status=2)的记录：显示通过/拒绝
    if (record.auditStatus === 2) {
      actions.unshift(
        {
          label: '通过',
          popConfirm: {
            title: '确认审核通过？通过后殷墟广场可见、可拾取',
            confirm: handleAudit.bind(null, record, true),
          },
        },
        {
          label: '拒绝',
          popConfirm: {
            title: '确认审核拒绝？拒绝后物品不再展示',
            confirm: handleAudit.bind(null, record, false),
          },
        },
      );
    }
    return actions;
  }

  /**
   * 单条审核（通过/拒绝）
   */
  async function handleAudit(record, pass) {
    const res = await auditBatch({ ids: record.id, pass });
    createMessage.success(res?.message || (pass ? '审核通过' : '审核拒绝'));
    reload();
  }

  /**
   * 单条撤回（仅待拾取 status=0，与批量下架同接口）
   */
  async function handleOffShelf(record) {
    const res = await offShelfBatch({ ids: record.id });
    createMessage.success(res?.message || '撤回成功');
    reload();
  }

  /**
   * 批量审核（仅待人工审核 audit_status=2 可审核）
   */
  function batchAudit(pass) {
    createConfirm({
      iconType: 'warning',
      title: pass ? '确认批量审核通过' : '确认批量审核拒绝',
      content: pass
        ? '通过后选中的物品（仅"待人工审核"状态生效）将在殷墟广场展示并可被拾取，是否继续？'
        : '拒绝后选中的物品（仅"待人工审核"状态生效）将不再展示且不可拾取，是否继续？',
      okText: '确认',
      cancelText: '取消',
      onOk: async () => {
        const res = await auditBatch({ ids: selectedRowKeys.value, pass });
        createMessage.success(res?.message || (pass ? '批量审核通过' : '批量审核拒绝'));
        selectedRowKeys.value = [];
        reload();
      },
    });
  }

  /**
   * 单条删除
   */
  async function handleDelete(record) {
    await deleteRuins({ id: record.id }, reload);
  }

  /**
   * 批量删除
   */
  async function batchHandleDelete() {
    await deleteBatch({ ids: selectedRowKeys.value }, () => {
      selectedRowKeys.value = [];
      reload();
    });
  }

  /**
   * 批量下架（仅待拾取状态可下架）
   */
  function batchHandleOffShelf() {
    createConfirm({
      iconType: 'warning',
      title: '确认下架',
      content: '下架后物品将从殷墟广场隐藏且不可拾取，是否继续？',
      okText: '确认',
      cancelText: '取消',
      onOk: async () => {
        const res = await offShelfBatch({ ids: selectedRowKeys.value });
        createMessage.success(res?.message || '批量下架成功');
        selectedRowKeys.value = [];
        reload();
      },
    });
  }

  /**
   * 打开指派弹窗
   */
  function openAssignModal() {
    assignKey.value = '';
    assignVisible.value = true;
  }

  /**
   * 批量指定拾取用户
   */
  async function handleAssign() {
    if (!assignKey.value.trim()) {
      createMessage.warning('请填写要指派的用户（手机号/用户名/用户Id）');
      return;
    }
    assignLoading.value = true;
    try {
      const res = await assignPickupBatch({ ids: selectedRowKeys.value, userKey: assignKey.value.trim() });
      createMessage.success(res?.message || '指派成功');
      assignVisible.value = false;
      selectedRowKeys.value = [];
      reload();
    } finally {
      assignLoading.value = false;
    }
  }
</script>

<style lang="less" scoped>
  .assign-tip {
    margin-top: 12px;
    color: #999;
    font-size: 12px;
    line-height: 1.6;
  }
</style>
