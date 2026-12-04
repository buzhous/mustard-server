package org.jeecg.modules.app.service.impl;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.entity.ItemRuins;
import org.jeecg.modules.app.entity.SensitiveWord;
import org.jeecg.modules.app.mapper.SensitiveWordMapper;
import org.jeecg.modules.app.service.ISensitiveWordService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 敏感词服务实现：内存 DFA（trie）匹配 + 定时比对 max(update_time) 自动重建缓存
 */
@Slf4j
@Service
public class SensitiveWordServiceImpl extends ServiceImpl<SensitiveWordMapper, SensitiveWord> implements ISensitiveWordService {

    /** 启用状态 */
    private static final int STATUS_ENABLED = 1;
    /** JSON 列扫描上限（单列字符数），防御异常超大快照拖垮匹配 */
    private static final int MAX_COLUMN_TEXT_LENGTH = 200_000;

    @Autowired
    private SensitiveWordMapper sensitiveWordMapper;

    /** DFA 根节点快照（volatile 整体替换，读写无锁） */
    private volatile TrieNode root = new TrieNode();
    private volatile boolean ready = false;
    private volatile Date cachedMaxUpdateTime;

    /** DFA trie 节点 */
    private static final class TrieNode {
        final Map<Character, TrieNode> children = new LinkedHashMap<>();
        boolean end;
    }

    @Override
    public void forceRefresh() {
        rebuild();
    }

    /**
     * 每 30s 比对词表 max(update_time)，变化则重建 DFA（多实例部署亦能自动收敛）
     */
    @Scheduled(fixedDelay = 30_000, initialDelay = 5_000)
    public void scheduledRefresh() {
        try {
            Date latest = sensitiveWordMapper.selectMaxUpdateTime();
            Date cached = cachedMaxUpdateTime;
            if (latest != null && (cached == null || latest.after(cached))) {
                rebuild();
            } else if (latest == null && cached != null) {
                rebuild();
            }
        } catch (Exception e) {
            log.warn("敏感词定时刷新失败，沿用现有词库缓存", e);
        }
    }

    private synchronized void rebuild() {
        try {
            List<SensitiveWord> words = this.list(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<SensitiveWord>()
                    .eq("status", STATUS_ENABLED));
            TrieNode newRoot = new TrieNode();
            int count = 0;
            for (SensitiveWord w : words) {
                String word = w.getWord();
                if (word == null || word.isBlank()) {
                    continue;
                }
                insertWord(newRoot, word.toLowerCase());
                count++;
            }
            this.root = newRoot;
            this.ready = true;
            this.cachedMaxUpdateTime = sensitiveWordMapper.selectMaxUpdateTime();
            log.info("敏感词库 DFA 重建完成，启用词数={}", count);
        } catch (Exception e) {
            // 词库重建失败沿用旧快照；首次失败保持 ready=false（matchAll 返回空，审核侧兜底转人工）
            log.warn("敏感词库 DFA 重建失败，沿用现有词库缓存", e);
        }
    }

    private void insertWord(TrieNode rootNode, String word) {
        TrieNode node = rootNode;
        for (int i = 0; i < word.length(); i++) {
            node = node.children.computeIfAbsent(word.charAt(i), k -> new TrieNode());
        }
        node.end = true;
    }

    @Override
    public List<String> matchAll(String text) {
        List<String> hits = new ArrayList<>();
        if (text == null || text.isEmpty() || !ready) {
            return hits;
        }
        String lowered = text.toLowerCase();
        TrieNode rootNode = this.root;
        for (int start = 0; start < lowered.length(); start++) {
            TrieNode node = rootNode.children.get(lowered.charAt(start));
            int end = start;
            while (node != null) {
                if (node.end) {
                    hits.add(lowered.substring(start, end + 1));
                }
                end++;
                if (end >= lowered.length()) {
                    break;
                }
                node = node.children.get(lowered.charAt(end));
            }
        }
        return hits;
    }

    @Override
    public List<String> scanItem(ItemRuins ruins) {
        LinkedHashSet<String> hits = new LinkedHashSet<>();
        collectHits(ruins.getName(), hits);
        collectHits(ruins.getDescription(), hits);
        collectJsonHits(ruins.getFields(), hits);
        collectJsonHits(ruins.getAttributes(), hits);
        collectJsonHits(ruins.getTags(), hits);
        collectJsonHits(ruins.getExtendData(), hits);
        return new ArrayList<>(hits);
    }

    private void collectHits(String text, LinkedHashSet<String> hits) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String scope = text.length() > MAX_COLUMN_TEXT_LENGTH ? text.substring(0, MAX_COLUMN_TEXT_LENGTH) : text;
        hits.addAll(matchAll(scope));
    }

    /** 递归收集 JSON（数组/对象）中全部字符串叶子值并逐段匹配 */
    private void collectJsonHits(String json, LinkedHashSet<String> hits) {
        if (json == null || json.isBlank()) {
            return;
        }
        Object parsed;
        try {
            parsed = JSONArray.parse(json);
        } catch (Exception e) {
            // 非法 JSON 兜底：按原文匹配
            collectHits(json, hits);
            return;
        }
        collectObjectHits(parsed, hits, 0);
    }

    private void collectObjectHits(Object value, LinkedHashSet<String> hits, int depth) {
        if (depth > 10) {
            return;
        }
        if (value instanceof String s) {
            collectHits(s, hits);
        } else if (value instanceof JSONObject obj) {
            for (Object v : obj.values()) {
                collectObjectHits(v, hits, depth + 1);
            }
        } else if (value instanceof JSONArray arr) {
            for (Object v : arr) {
                collectObjectHits(v, hits, depth + 1);
            }
        }
        // 数值/布尔等非字符串叶子不参与敏感词匹配（天然只覆盖 string/text 类型字段）
    }
}
