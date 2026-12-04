import { h } from 'vue';
import { Tag } from 'ant-design-vue';
import { BasicColumn, FormSchema } from '/@/components/Table';

/** 词类别（与种子词类别一致） */
export const WORD_CATEGORY_OPTIONS = ['赌博', '色情', '诈骗', '广告', '暴恐', '违禁品', '涉政', '贪腐', '其他'].map((c) => ({
  label: c,
  value: c,
}));

/** 词状态 */
export const WORD_STATUS_OPTIONS = [
  { label: '启用', value: 1, color: 'green' },
  { label: '停用', value: 0, color: 'default' },
];

export const columns: BasicColumn[] = [
  {
    title: '敏感词',
    dataIndex: 'word',
    width: 180,
    align: 'left',
  },
  {
    title: '类别',
    dataIndex: 'category',
    width: 100,
  },
  {
    title: '状态',
    dataIndex: 'status',
    width: 90,
    customRender: ({ text }) => {
      const option = WORD_STATUS_OPTIONS.find((item) => item.value == text);
      return h(Tag, { color: option?.color || 'default' }, () => option?.label || '未知');
    },
  },
  {
    title: '备注',
    dataIndex: 'remark',
    width: 200,
    ellipsis: true,
    customRender: ({ text }) => text || '-',
  },
  {
    title: '更新时间',
    dataIndex: 'updateTime',
    width: 150,
  },
  {
    title: '创建时间',
    dataIndex: 'createTime',
    width: 150,
  },
];

export const searchFormSchema: FormSchema[] = [
  {
    field: 'word',
    label: '敏感词',
    component: 'JInput',
    colProps: { span: 6 },
  },
  {
    field: 'category',
    label: '类别',
    component: 'Select',
    componentProps: {
      options: WORD_CATEGORY_OPTIONS,
      allowClear: true,
    },
    colProps: { span: 6 },
  },
  {
    field: 'status',
    label: '状态',
    component: 'Select',
    componentProps: {
      options: WORD_STATUS_OPTIONS.map(({ label, value }) => ({ label, value })),
      allowClear: true,
    },
    colProps: { span: 6 },
  },
];
