import { defHttp } from '/@/utils/http/axios';

enum Api {
  list = '/sensitive/word/list',
  add = '/sensitive/word/add',
  edit = '/sensitive/word/edit',
  delete = '/sensitive/word/delete',
  deleteBatch = '/sensitive/word/deleteBatch',
  refreshCache = '/sensitive/word/refreshCache',
}

/**
 * 敏感词分页列表查询
 * @param params
 */
export const list = (params) => {
  return defHttp.get({ url: Api.list, params });
};

/**
 * 新增敏感词
 * @param params
 */
export const add = (params) => {
  return defHttp.post({ url: Api.add, params });
};

/**
 * 编辑敏感词
 * @param params
 */
export const edit = (params) => {
  return defHttp.put({ url: Api.edit, params });
};

/**
 * 单条删除
 * @param params
 */
export const deleteWord = (params, handleSuccess) => {
  return defHttp.delete({ url: Api.delete, data: params }, { joinParamsToUrl: true }).then(() => {
    handleSuccess();
  });
};

/**
 * 批量删除
 * @param params
 */
export const deleteBatch = (params, handleSuccess) => {
  return defHttp.delete({ url: Api.deleteBatch, data: params }, { joinParamsToUrl: true }).then(() => {
    handleSuccess();
  });
};

/**
 * 手动刷新词库 DFA 缓存
 */
export const refreshCache = () => {
  return defHttp.put({ url: Api.refreshCache });
};
