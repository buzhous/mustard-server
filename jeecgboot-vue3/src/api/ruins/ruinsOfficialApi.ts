import { defHttp } from '/@/utils/http/axios';

enum Api {
  add = '/ruins/admin/official/item/add',
  edit = '/ruins/admin/official/item/edit',
  list = '/ruins/admin/official/item/list',
  shelf = '/ruins/admin/official/item/shelf',
  offShelf = '/ruins/admin/official/item/offShelf',
  delete = '/ruins/admin/official/item/delete',
}

/**
 * 官方建档物品（殷墟官方账号名下建档，未丢弃）
 * @param params {name, level, description, coverUrl, tags, price, latitude, longitude, address}
 */
export const addOfficialItem = (params) => {
  return defHttp.post({ url: Api.add, params });
};

/**
 * 编辑官方物品（同步官方账号三表与在殷墟待拾取记录展示）
 * @param params {itemId, name, level, description, coverUrl, tags, price, latitude, longitude, address}
 */
export const editOfficialItem = (params) => {
  return defHttp.put({ url: Api.edit, params });
};

/**
 * 官方物品分页列表（含丢弃状态/拾取统计/定位地址）
 * @param params {pageNo, pageSize, keyword, level, shelfStatus}
 */
export const officialItemList = (params) => {
  return defHttp
    .get({ url: Api.list, params }, { successMessageMode: 'none' })
    .then((res: any) => {
      const records = res?.records ?? [];
      const pageNo = res?.pageNo ?? params?.pageNo ?? 1;
      const pageSize = res?.pageSize ?? params?.pageSize ?? 10;
      const base = (pageNo - 1) * pageSize;
      const total = res?.total ?? (records.length < pageSize ? base + records.length : base + pageSize + 1);
      return { records, total };
    });
};

/**
 * 丢弃殷墟（丢入殷墟广场待拾取，官方免审直接可见）
 * @param params {itemId}
 */
export const shelfOfficialItem = (params) => {
  return defHttp.put({ url: Api.shelf, data: params }, { joinParamsToUrl: true });
};

/**
 * 收回（仅在殷墟待拾取记录可收回，收回后广场不可见）
 * @param params {itemId}
 */
export const offShelfOfficialItem = (params) => {
  return defHttp.put({ url: Api.offShelf, data: params }, { joinParamsToUrl: true });
};

/**
 * 删除官方物品（未在殷墟可删除）
 * @param params {itemId}
 */
export const deleteOfficialItem = (params) => {
  return defHttp.delete({ url: Api.delete, data: params }, { joinParamsToUrl: true });
};
