package org.jeecg.modules.app.service;

import com.baomidou.mybatisplus.extension.service.IService;
import org.jeecg.modules.app.entity.ItemRuins;
import org.jeecg.modules.app.entity.SensitiveWord;

import java.util.List;

/**
 * 敏感词服务：词库管理 + DFA 匹配（殷墟丢弃审核用）
 */
public interface ISensitiveWordService extends IService<SensitiveWord> {

    /**
     * 返回文本中命中的全部敏感词（去重，忽略大小写）；词库不可用/为空时返回空列表
     */
    List<String> matchAll(String text);

    /**
     * 扫描殷墟记录全部文本（名称/描述 + fields/attributes/tags/extendData JSON 的字符串叶子值），
     * 返回命中敏感词列表（去重）
     */
    List<String> scanItem(ItemRuins ruins);

    /**
     * 立即重建词库 DFA 缓存（admin 增删改后调用）
     */
    void forceRefresh();
}
