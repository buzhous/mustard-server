package org.jeecg.modules.app.aiport;

import org.jeecg.modules.ai.port.FieldCatalogPort;
import org.jeecg.modules.app.entity.FieldElement;
import org.jeecg.modules.app.service.IBaseFieldService;

import java.util.List;

/**
 * 组件规则端口桥接实现：ai 模块经此读取字段字典组件规则（规则入表，读路径走 service 缓存）
 */
public class AiFieldCatalogPortImpl implements FieldCatalogPort {

    private final IBaseFieldService baseFieldService;

    public AiFieldCatalogPortImpl(IBaseFieldService baseFieldService) {
        this.baseFieldService = baseFieldService;
    }

    @Override
    public List<AiComponentRule> listRules() {
        return baseFieldService.getAllFields().stream()
                .filter(f -> f.getStatus() != null && f.getStatus() == 1)
                .map(f -> new AiComponentRule(f.getElement(), f.getName(), f.getSensitivity(),
                        f.getVisible(), f.getContentRule()))
                .toList();
    }
}
