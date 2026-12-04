import { h } from 'vue';
import { Tag } from 'ant-design-vue';
import { BasicColumn, FormSchema } from '/@/components/Table';

/** 人工审核池状态（池内仅两种：未审核0 / 待人工审核2） */
export const AUDIT_POOL_STATUS_OPTIONS = [
  { label: '未审核', value: 0, color: 'orange' },
  { label: '待人工审核', value: 2, color: 'red' },
];

export const poolAuditStatusLabel = (value) =>
  AUDIT_POOL_STATUS_OPTIONS.find((item) => item.value == value)?.label || '未知';

export const columns: BasicColumn[] = [
  {
    title: '物品名称',
    dataIndex: 'name',
    width: 180,
    align: 'left',
  },
  {
    title: '数量',
    dataIndex: 'quantity',
    width: 70,
  },
  {
    title: '审核状态',
    dataIndex: 'auditStatus',
    width: 110,
    customRender: ({ text }) => {
      const option = AUDIT_POOL_STATUS_OPTIONS.find((item) => item.value == text);
      return h(Tag, { color: option?.color || 'default' }, () => option?.label || '未知');
    },
  },
  {
    title: '命中敏感词',
    dataIndex: 'auditHitWords',
    width: 150,
    ellipsis: true,
    customRender: ({ text }) => text || '-',
  },
  {
    title: '指定拾取用户',
    dataIndex: 'pickupUserName',
    width: 110,
    customRender: ({ text }) => text || '-',
  },
  {
    title: '入池时间',
    dataIndex: 'updateTime',
    width: 150,
  },
];

export const searchFormSchema: FormSchema[] = [
  {
    field: 'name',
    label: '物品名称',
    component: 'JInput',
    colProps: { span: 6 },
  },
  {
    field: 'auditStatus',
    label: '审核状态',
    component: 'Select',
    componentProps: {
      options: AUDIT_POOL_STATUS_OPTIONS.map(({ label, value }) => ({ label, value })),
      allowClear: true,
    },
    colProps: { span: 6 },
  },
];
