package org.jeecg.modules.app.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import com.alibaba.druid.util.StringUtils;
import com.alibaba.fastjson.JSON;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.fields.ElementAttributeVO;
import org.jeecg.modules.app.bean.vo.fields.ElementContentVO;
import org.jeecg.modules.app.bean.vo.fields.ElementTagVO;
import org.jeecg.modules.app.bean.vo.fields.ExtendDataVO;
import org.jeecg.modules.app.bean.vo.fields.FieldElementVO;
import org.jeecg.modules.app.bean.vo.queue.ItemSyncReqVO;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class FieldElementUtil {

    /**
     * 拓展数据（extend_data）JSON 序列化大小上限：1MB（UTF-8 字节）。
     * 防止附录（如藏宝图 notes）无限膨胀撑爆 extend_data 列与同步链路
     */
    public static final int MAX_EXTEND_DATA_BYTES = 1024 * 1024;

    /** 藏宝图玩法：藏宝状态字段元素（字典内 element 34，App 勾选面板不提供选择） */
    public static final int TREASURE_STATUS_ELEMENT = 34;

    /** 藏宝图玩法：藏宝状态值（0 未挖宝 / 1 已挖宝），由挖宝打卡翻转，已挖宝后不可再修改 */
    public static final String TREASURE_STATUS_UNDIG = "0";
    public static final String TREASURE_STATUS_DUG = "1";

    /**
     * 拓展数据大小校验：将 ExtendDataVO JSON 序列化（与 convertToJsonFields
     * 落库口径一致）后限制在 1MB 内（UTF-8 字节），超限拒收
     */
    public static void checkExtendDataSize(ExtendDataVO extendData) {
        if (extendData == null) {
            return;
        }
        try {
            String json = JSON.toJSONString(extendData);
            if (json != null
                    && json.getBytes(StandardCharsets.UTF_8).length > MAX_EXTEND_DATA_BYTES) {
                throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR, "拓展数据超过大小限制（1MB）");
            }
        } catch (AppException e) {
            throw e;
        } catch (Exception e) {
            // 序列化异常按非法数据处理
            throw new AppException(ExceptionEnum.REQUEST_PARAM_ERROR, "拓展数据格式非法");
        }
    }

    /**
     * 藏宝状态锁：已挖宝的藏宝图（现状 fields 元素 34 =「已挖宝」）不允许再修改藏宝状态——
     * 编辑上行 fields 带元素 34 时强制回写「已挖宝」；缺失时补注入（防全量覆盖丢字段）。
     * 现状快照解析失败按未锁处理（不阻断普通编辑链路）
     *
     * @param req               编辑上行请求（fields 就地锁定）
     * @param currentFieldsJson 现有物品 fields 快照（ItemSync.fields JSON 字符串）
     */
    public static void lockTreasureStatus(ItemSyncReqVO req, String currentFieldsJson) {
        if (req == null || req.getFields() == null) {
            return;
        }
        if (!TREASURE_STATUS_DUG.equals(currentTreasureStatus(currentFieldsJson))) {
            return;
        }
        boolean found = false;
        for (FieldElementVO field : req.getFields()) {
            if (field != null && TREASURE_STATUS_ELEMENT == field.getElement()) {
                found = true;
                ElementContentVO content = field.getContent();
                if (content == null) {
                    content = new ElementContentVO();
                    field.setContent(content);
                }
                content.setValue(TREASURE_STATUS_DUG);
                break;
            }
        }
        if (!found) {
            req.getFields().add(
                    new FieldElementVO()
                            .setElement(TREASURE_STATUS_ELEMENT)
                            .setName("藏宝状态")
                            .setSort(TREASURE_STATUS_ELEMENT)
                            .setVisible(0)
                            .setContent(new ElementContentVO().setValue(TREASURE_STATUS_DUG))
            );
        }
    }

    /** 现有 fields 快照中元素 34 的状态值（'1'=已挖宝；缺失/解析失败返回空串） */
    private static String currentTreasureStatus(String fieldsJson) {
        if (StringUtils.isEmpty(fieldsJson)) {
            return "";
        }
        try {
            List<FieldElementVO> fields = JSON.parseArray(fieldsJson, FieldElementVO.class);
            if (fields == null) {
                return "";
            }
            for (FieldElementVO field : fields) {
                if (field == null || field.getElement() == null
                        || TREASURE_STATUS_ELEMENT != field.getElement()) {
                    continue;
                }
                ElementContentVO content = field.getContent();
                Object value = content == null ? null : content.getValue();
                return value == null ? "" : String.valueOf(value);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /**
     * 反向转换：将VO对象的List/Object字段转换为JSON字符串
     * 根据源对象的字段进行反向转换：
     * - List字段转换为JSON数组字符串
     * - Object字段转换为JSON对象字符串
     *
     * @param source 源对象（包含List/Object字段）
     * @param target 目标对象（包含String类型字段用于存储JSON）
     * @param <T> 源对象类型
     * @param <R> 目标对象类型
     * @return 转换后的目标对象
     */
    public static <T, R> R convertToJsonFields(T source, R target) {
        // 先拷贝类型匹配的字段
        BeanUtil.copyProperties(source, target, CopyOptions.create()
                .ignoreNullValue()
                .ignoreError()
        );
        // 定义需要转换为JSON的字段映射
        String[] jsonFields = {"fields", "tags", "attributes", "extendData"};
        for (String fieldName : jsonFields) {
            try {
                // 获取源对象的字段值
                Method getter = source.getClass().getMethod("get" + capitalize(fieldName));
                Object value = getter.invoke(source);
                if (value != null) {
                    // 将值转换为JSON字符串
                    String jsonStr = JSON.toJSONString(value);
                    // 设置到目标对象
                    Method setter = target.getClass().getMethod("set" + capitalize(fieldName), String.class);
                    setter.invoke(target, jsonStr);
                }
            } catch (Exception e) {
                // 字段不存在或类型不匹配，跳过
            }
        }
        return target;
    }

    // =======================================================================================================

    /**
     * 通用对象转换方法
     * 根据目标对象的字段进行智能转换：
     * - 基础类型字段直接拷贝
     * - JSON字符串字段自动解析为对应的List或Object
     *
     * @param source 源对象
     * @param target 目标对象
     * @param <T> 源对象类型
     * @param <R> 目标对象类型
     * @return 转换后的目标对象
     */
    public static <T, R> R convertObject(T source, R target) {
        // 拷贝类型匹配的字段，忽略类型不匹配的字段
        BeanUtil.copyProperties(source, target, CopyOptions.create()
                .ignoreNullValue()
                .ignoreError()
        );

        // 通过反射获取源对象的属性值
        String fieldsStr = getFieldValue(source, "fields");
        String tagsStr = getFieldValue(source, "tags");
        String attributesStr = getFieldValue(source, "attributes");
        String extendDataStr = getFieldValue(source, "extendData");

        // 根据目标对象的字段进行转换
        setFieldValueIfExists(target, "fields", fieldsStr, FieldElementVO.class);
        setFieldValueIfExists(target, "tags", tagsStr, ElementTagVO.class);
        setFieldValueIfExists(target, "attributes", attributesStr, ElementAttributeVO.class);
        setFieldValueIfExists(target, "extendData", extendDataStr, ExtendDataVO.class);

        return target;
    }

    // =======================================================================================================

    /**
     * 通过反射获取对象的字段值
     */
    private static <T> String getFieldValue(T obj, String fieldName) {
        try {
            Method getter = obj.getClass().getMethod("get" + capitalize(fieldName));
            Object value = getter.invoke(obj);
            return value != null ? value.toString() : null;
        } catch (Exception e) {
            // 字段不存在或其他异常，返回null
            return null;
        }
    }

    /**
     * 如果目标对象存在指定字段，则设置其值（JSON字符串转对象）
     */
    private static <R, V> void setFieldValueIfExists(R target, String fieldName, String jsonStr, Class<V> valueType) {
        if (StringUtils.isEmpty(jsonStr)) {
            return;
        }

        try {
            Method setter = target.getClass().getMethod("set" + capitalize(fieldName), java.util.List.class);
            // 目标字段是List类型，解析为List
            java.util.List<V> list = JSON.parseArray(jsonStr, valueType);
            setter.invoke(target, list);
        } catch (NoSuchMethodException e) {
            // 目标对象没有该List字段，尝试作为单个对象设置
            try {
                Method objSetter = target.getClass().getMethod("set" + capitalize(fieldName), valueType);
                Object obj = JSON.parseObject(jsonStr, valueType);
                objSetter.invoke(target, obj);
            } catch (Exception ex) {
                // 目标对象也没有该Object字段，忽略
            }
        } catch (Exception e) {
            // 其他异常，忽略
        }
    }

    /**
     * 首字母大写
     */
    private static String capitalize(String str) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        return str.substring(0, 1).toUpperCase() + str.substring(1);
    }

}