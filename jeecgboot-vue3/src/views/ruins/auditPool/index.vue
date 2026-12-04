<template>
  <div>
    <BasicTable @register="registerTable" :rowSelection="rowSelection">
      <template #tableTitle>
        <a-button type="primary" pre-icon="ant-design:check-outlined" @click="batchAudit(true)">批量通过</a-button>
        <a-button danger pre-icon="ant-design:close-outlined" class="reject-btn" @click="batchAudit(false)">批量拒绝</a-button>
        <span class="pool-tip">池内为丢弃后待自动审核与命中敏感词的物品；通过后殷墟广场可见、可拾取</span>
      </template>
      <template #action="{ record }">
        <TableAction :actions="getActions(record)" />
      </template>
    </BasicTable>
  </div>
</template>

<script lang="ts" name="ruins-audit-pool" setup>
  import { BasicTable, TableAction } from '/@/components/Table';
  import { useListPage } from '/@/hooks/system/useListPage';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { auditPoolList, auditBatch } from '/@/api/ruins/ruinsAdminApi';
  import { columns, searchFormSchema } from './data';

  const { createMessage, createConfirm } = useMessage();

  // 列表页面公共参数、方法
  const { tableContext } = useListPage({
    designScope: 'ruins-audit-pool-template',
    tableProps: {
      title: '人工审核池',
      api: auditPoolList,
      columns: columns,
      actionColumn: {
        width: 140,
      },
      formConfig: {
        labelWidth: 80,
        schemas: searchFormSchema,
      },
    },
  });

  const [registerTable, { reload }, { rowSelection, selectedRowKeys }] = tableContext;

  /**
   * 操作列定义（池内记录均可通过/拒绝）
   */
  function getActions(record) {
    return [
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
          title: '确认审核拒绝？拒绝后物品不再展示且不可拾取',
          confirm: handleAudit.bind(null, record, false),
        },
      },
    ];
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
   * 批量审核（通过/拒绝，池内记录均可操作；自动审核以 CAS 落定不会覆盖人工结论）
   */
  function batchAudit(pass) {
    if (selectedRowKeys.value.length === 0) {
      createMessage.warning('请先勾选要审核的物品');
      return;
    }
    createConfirm({
      iconType: 'warning',
      title: pass ? '确认批量审核通过' : '确认批量审核拒绝',
      content: pass
        ? '通过后选中的物品将在殷墟广场展示并可被拾取，是否继续？'
        : '拒绝后选中的物品将不再展示且不可拾取，是否继续？',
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
</script>

<style lang="less" scoped>
  .reject-btn {
    margin-left: 8px;
  }

  .pool-tip {
    margin-left: 12px;
    font-size: 12px;
    color: #999;
  }
</style>
