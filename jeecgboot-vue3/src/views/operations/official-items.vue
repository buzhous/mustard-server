<template>
  <div>
    <BasicTable @register="registerTable">
      <template #tableTitle>
        <a-button type="primary" preIcon="ant-design:plus-outlined" @click="openAdd">官方建档</a-button>
        <span class="table-tip">殷墟官方账号名下物品，与用户物品管理逻辑一致：丢弃进殷墟、收回、删除</span>
      </template>
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'name'">
          <a @click="openDetail(record)" style="display: inline-flex; align-items: center; gap: 4px">
            <a-avatar v-if="record.cover" :src="record.cover" :size="22" shape="square" />
            {{ record.name || record.itemId }}
          </a>
        </template>
        <template v-else-if="column.key === 'shelfStatusText'">
          <a-tag :color="record.shelfStatus === 1 ? 'success' : 'default'">{{ record.shelfStatusText }}</a-tag>
        </template>
        <template v-else-if="column.key === 'tagsText'">
          <template v-if="record.tagsText">
            <a-tag v-for="t in record.tagsText.split('，')" :key="t" color="blue" style="margin-inline-end: 4px">{{ t }}</a-tag>
          </template>
          <span v-else>-</span>
        </template>
        <template v-else-if="column.key === 'price'">
          {{ record.price != null ? `¥${record.price}` : '-' }}
        </template>
        <template v-else-if="column.key === 'action'">
          <TableAction
            :actions="[
              {
                label: '编辑',
                onClick: openEdit.bind(null, record),
              },
              {
                label: '丢弃',
                ifShow: record.shelfStatus !== 1,
                popConfirm: { title: '确认丢弃到殷墟？丢弃后 App 广场可见、可拾取', confirm: handleDrop.bind(null, record) },
              },
              {
                label: '删除',
                color: 'error',
                popConfirm: {
                  title:
                    record.shelfStatus === 1
                      ? '该物品在殷墟，删除将一并撤回广场记录，确认删除？'
                      : '确认删除该官方物品？',
                  confirm: handleDelete.bind(null, record),
                },
              },
            ]"
          />
        </template>
      </template>
    </BasicTable>

    <!-- 官方建档 / 编辑（抽屉） -->
    <a-drawer v-model:open="formOpen" :title="editingItemId ? '编辑物品' : '官方建档'" :width="560" destroy-on-close>
      <a-form ref="formRef" :model="formState" :rules="addRules" :labelCol="{ style: { width: '100px' } }" class="add-form">
        <a-form-item label="物品名称" name="name">
          <a-input v-model:value="formState.name" placeholder="请输入物品名称" :maxlength="50" allow-clear />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="等级" name="level">
              <a-select v-model:value="formState.level" :options="levelOptions" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="价格" name="price">
              <a-input-number v-model:value="formState.price" style="width: 100%" placeholder="默认 0" :min="0" :max="999999" :precision="2" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="标签" name="tags">
          <a-input v-model:value="formState.tags" placeholder="逗号分隔（选填），App 广场渲染彩色标签" :maxlength="100" allow-clear />
        </a-form-item>
        <a-form-item label="封面图片" name="coverUrl">
          <JImageUpload v-model:value="formState.coverUrl" :fileMax="3" bizPath="ruins" text="上传封面" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="纬度" name="latitude">
              <a-input-number v-model:value="formState.latitude" style="width: 100%" placeholder="选填，成对" :min="-90" :max="90" :precision="6" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="经度" name="longitude">
              <a-input-number v-model:value="formState.longitude" style="width: 100%" placeholder="选填，成对" :min="-180" :max="180" :precision="6" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="定位地址" name="address">
          <a-input v-model:value="formState.address" placeholder="选填，App 附近卡片展示" :maxlength="60" allow-clear />
        </a-form-item>
        <a-form-item label="物品描述" name="description">
          <a-textarea v-model:value="formState.description" placeholder="物品描述（选填）" :rows="3" :maxlength="200" show-count />
        </a-form-item>
        <div class="form-hint">
          {{ editingItemId ? '编辑将同步官方账号三表与在殷墟待拾取记录的展示；定位清空则不再参与「附近」检索' : '定位成对填写后，丢弃进殷墟的物品可在 App「附近」TAB 按距离检索' }}
        </div>
      </a-form>
      <template #footer>
        <a-space>
          <a-button @click="formOpen = false">取消</a-button>
          <a-button type="primary" :loading="saving" @click="handleSave">确定</a-button>
        </a-space>
      </template>
    </a-drawer>

    <!-- 详情抽屉：与用户物品管理详情一致的全字段展示 -->
    <a-drawer v-model:open="detailOpen" title="官方物品详情" :width="480" placement="right">
      <a-descriptions :column="1" bordered size="small" v-if="detailRecord">
        <a-descriptions-item label="物品名称">{{ detailRecord.name }}</a-descriptions-item>
        <a-descriptions-item label="等级">等级 {{ detailRecord.level }}</a-descriptions-item>
        <a-descriptions-item label="价格">{{ detailRecord.price != null ? `¥${detailRecord.price}` : '-' }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="detailRecord.shelfStatus === 1 ? 'success' : 'default'">{{ detailRecord.shelfStatusText }}</a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="累计拾取">{{ detailRecord.pickedCount ?? 0 }}</a-descriptions-item>
        <a-descriptions-item label="标签">{{ detailRecord.tagsText || '-' }}</a-descriptions-item>
        <a-descriptions-item label="定位地址">{{ detailRecord.locationText || '无定位（不参与附近检索）' }}</a-descriptions-item>
        <a-descriptions-item label="物品描述">{{ detailRecord.description || '-' }}</a-descriptions-item>
        <a-descriptions-item label="建档时间">{{ detailRecord.createTime }}</a-descriptions-item>
      </a-descriptions>
      <a-image v-if="detailRecord?.cover" :src="detailRecord.cover" :width="160" style="margin-top: 12px; border-radius: 8px" />
    </a-drawer>
  </div>
</template>

<script lang="ts" name="operations-official-items" setup>
  import { reactive, ref } from 'vue';
  import { BasicTable, TableAction, useTable } from '/@/components/Table';
  import { useMessage } from '/@/hooks/web/useMessage';
  import { JImageUpload } from '/@/components/Form';
  import { addOfficialItem, editOfficialItem, officialItemList, shelfOfficialItem, deleteOfficialItem } from '/@/api/ruins/ruinsOfficialApi';

  const { createMessage } = useMessage();

  const levelOptions = [1, 2, 3, 4, 5].map((v) => ({ label: `等级 ${v}`, value: v }));

  const columns = [
    { title: '物品名称', dataIndex: 'name', key: 'name', width: 180 },
    { title: '等级', dataIndex: 'level', width: 70, align: 'center' },
    { title: '价格', dataIndex: 'price', key: 'price', width: 90 },
    { title: '状态', dataIndex: 'shelfStatusText', key: 'shelfStatusText', width: 110, align: 'center' },
    { title: '累计拾取', dataIndex: 'pickedCount', width: 90, align: 'center' },
    { title: '定位地址', dataIndex: 'locationText', width: 170, ellipsis: true },
    { title: '标签', dataIndex: 'tagsText', key: 'tagsText', width: 160, ellipsis: true },
    { title: '描述', dataIndex: 'description', ellipsis: true },
    { title: '建档时间', dataIndex: 'createTime', width: 170 },
  ];

  const searchFormSchema = [
    { label: '物品名称', field: 'keyword', component: 'Input', componentProps: { placeholder: '请输入物品名称', allowClear: true }, colProps: { span: 6 } },
    { label: '等级', field: 'level', component: 'Select', componentProps: { options: levelOptions, allowClear: true, placeholder: '请选择等级' }, colProps: { span: 6 } },
    {
      label: '状态',
      field: 'shelfStatus',
      component: 'Select',
      componentProps: { options: [{ label: '在殷墟待拾取', value: 1 }, { label: '未丢弃', value: 0 }], allowClear: true, placeholder: '请选择状态' },
      colProps: { span: 6 },
    },
  ];

  const [registerTable, { reload }] = useTable({
    title: '官方物品',
    api: officialItemList,
    rowKey: 'itemId',
    columns,
    canResize: false,
    showTableSetting: true,
    formConfig: { schemas: searchFormSchema, autoSubmitOnEnter: true },
    actionColumn: { width: 170, dataIndex: 'action' },
    beforeFetch: (params) => ({ ...params, pageNo: params.pageNo ?? 1 }),
  });

  // ---------- 官方建档 / 编辑（抽屉） ----------
  const formOpen = ref(false);
  const saving = ref(false);
  const editingItemId = ref('');
  const formRef = ref();
  const formState = reactive({
    name: '',
    level: 1,
    price: undefined as number | undefined,
    tags: '',
    coverUrl: '',
    latitude: undefined as number | undefined,
    longitude: undefined as number | undefined,
    address: '',
    description: '',
  });
  const addRules = { name: [{ required: true, message: '请输入物品名称', trigger: 'blur' }] };

  function openAdd() {
    editingItemId.value = '';
    resetForm();
    formOpen.value = true;
  }

  function openEdit(record: Recordable) {
    editingItemId.value = record.itemId;
    formState.name = record.name ?? '';
    formState.level = Number(record.level ?? 1);
    formState.price = record.price == null ? undefined : Number(record.price);
    formState.tags = record.tagsText ?? '';
    formState.coverUrl = record.cover ?? '';
    formState.latitude = record.latitude == null ? undefined : Number(record.latitude);
    formState.longitude = record.longitude == null ? undefined : Number(record.longitude);
    formState.address = record.locationText ?? '';
    formState.description = record.description ?? '';
    formOpen.value = true;
  }

  async function handleSave() {
    await formRef.value.validate();
    saving.value = true;
    try {
      const payload: Record<string, any> = {
        name: formState.name.trim(),
        level: formState.level,
        price: formState.price ?? 0,
        tags: formState.tags?.trim() || '',
        coverUrl: formState.coverUrl || '',
        description: formState.description?.trim() || '',
      };
      // 定位成对提交（丢弃进殷墟后参与 App「附近」检索），只填其一时提示且本次不含定位
      if (formState.latitude != null && formState.longitude != null) {
        payload.latitude = formState.latitude;
        payload.longitude = formState.longitude;
        payload.address = formState.address?.trim() || '';
      } else if (formState.latitude != null || formState.longitude != null) {
        createMessage.warning('定位纬度与经度需成对填写，本次提交不含定位');
      }
      if (editingItemId.value) {
        payload.itemId = editingItemId.value;
        const res = await editOfficialItem(payload);
        createMessage.success(res?.message || '编辑成功');
      } else {
        await addOfficialItem(payload);
        createMessage.success('官方物品建档成功，可丢弃到殷墟');
      }
      formOpen.value = false;
      resetForm();
      editingItemId.value = '';
      reload();
    } finally {
      saving.value = false;
    }
  }

  function resetForm() {
    formState.name = '';
    formState.level = 1;
    formState.price = undefined;
    formState.tags = '';
    formState.coverUrl = '';
    formState.latitude = undefined;
    formState.longitude = undefined;
    formState.address = '';
    formState.description = '';
  }

  // ---------- 详情抽屉 ----------
  const detailOpen = ref(false);
  const detailRecord = ref<Recordable | null>(null);
  function openDetail(record: Recordable) {
    detailRecord.value = record;
    detailOpen.value = true;
  }

  // ---------- 丢弃 / 删除（撤回在「殷墟管理」中操作；删除时在殷墟的物品由后端一并撤回） ----------
  async function handleDrop(record) {
    const res = await shelfOfficialItem({ itemId: record.itemId });
    createMessage.success(res?.message || '丢弃成功');
    reload();
  }

  async function handleDelete(record) {
    const res = await deleteOfficialItem({ itemId: record.itemId });
    createMessage.success(res?.message || '删除成功');
    reload();
  }
</script>

<style lang="less" scoped>
  .table-tip {
    margin-left: 12px;
    font-size: 12px;
    color: #999;
  }

  .add-form {
    padding-top: 8px;
  }

  .form-hint {
    padding-left: 100px;
    font-size: 12px;
    color: #999;
  }
</style>
