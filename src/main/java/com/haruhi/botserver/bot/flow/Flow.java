package com.haruhi.botserver.bot.flow;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一条流程：若干棵树的根节点 + 一份配置。
 * <p>
 * 一个 handler 通常只建一条 Flow；同一业务里互不相干的多组命令可以挂成多个根节点，
 * 也可以拆成多条 Flow（各自的会话、各自的过期时间）。
 * <p>
 * {@code id} 会进会话 key（{@code flow:<id>:...}），所以必须全局唯一：
 * 两个描述同一功能的 handler 用同一个 id，会话就会互相串味。
 * 节点 id 只要求在本流程内唯一。
 *
 * @param <D> 节点自定义数据类型
 */
public final class Flow<D> {

    private final String id;
    private final FlowOptions options;
    private final List<FlowNode<D>> roots;
    private final Map<String, FlowNode<D>> index;

    private Flow(final String id, final FlowOptions options, final List<FlowNode<D>> roots,
                 final Map<String, FlowNode<D>> index) {
        this.id = id;
        this.options = options;
        this.roots = roots;
        this.index = index;
    }

    public String id() {
        return id;
    }

    public FlowOptions options() {
        return options;
    }

    public List<FlowNode<D>> roots() {
        return roots;
    }

    /**
     * 按 id 找节点，找不到返回 null
     */
    public FlowNode<D> node(final String nodeId) {
        return nodeId == null ? null : index.get(nodeId);
    }

    public static <D> Builder<D> builder(final String flowId) {
        return new Builder<>(flowId);
    }

    public static final class Builder<D> {

        private final String id;
        private final List<FlowNode.Builder<D>> roots = new ArrayList<>();
        private FlowOptions options = FlowOptions.defaults();

        private Builder(final String id) {
            this.id = id;
        }

        public Builder<D> options(final FlowOptions options) {
            if (options != null) {
                this.options = options;
            }
            return this;
        }

        public Builder<D> root(final FlowNode.Builder<D> root) {
            this.roots.add(root);
            return this;
        }

        public Flow<D> build() {
            if (StringUtils.isBlank(id)) {
                throw new IllegalArgumentException("flow id 不能为空");
            }
            if (roots.isEmpty()) {
                throw new IllegalArgumentException("flow 至少需要一个根节点: " + id);
            }
            Map<String, FlowNode<D>> index = new LinkedHashMap<>();
            List<FlowNode<D>> built = new ArrayList<>(roots.size());
            for (FlowNode.Builder<D> root : roots) {
                built.add(root.build(null, index));
            }
            return new Flow<>(id, options, List.copyOf(built), Map.copyOf(index));
        }
    }
}
