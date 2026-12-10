package com.haruhi.botserver.bot.flow;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 一个流程节点：定义期的静态数据 + 一个动作。
 * <p>
 * 节点构建完成后不可变，可以被任意数量的会话共享；所有运行态都在
 * {@link FlowSession} 与 {@link NodeContext} 里，别往 {@link #data()} 里写东西。
 *
 * @param <D> 节点自定义数据类型
 */
public final class FlowNode<D> {

    private final String id;
    private final String label;
    private final D data;
    private final NodeAction<D> action;
    private final boolean terminate;
    private final FlowNode<D> parent;
    /** 只在 {@link Builder#build} 期间赋值一次，之后只读 */
    private List<FlowNode<D>> children = Collections.emptyList();

    private FlowNode(final Builder<D> builder, final FlowNode<D> parent) {
        this.id = builder.id;
        this.label = StringUtils.isBlank(builder.label) ? builder.id : builder.label;
        this.data = builder.data;
        this.action = builder.action;
        this.terminate = builder.terminate;
        this.parent = parent;
    }

    /**
     * 节点 id：流程内唯一，跳转的寻址依据
     */
    public String id() {
        return id;
    }

    /**
     * 人类可读的名字，只用于日志；不参与寻址，所以允许重复
     */
    public String label() {
        return label;
    }

    public D data() {
        return data;
    }

    public NodeAction<D> action() {
        return action;
    }

    /**
     * 声明式终止：该节点匹配后自动结束，不再进入子节点（等价于 action 返回 {@link NodeResult#end()}）。
     * 用于"这层以后可能会挂子节点，但现在必须先收尾"的场景。
     */
    public boolean terminate() {
        return terminate;
    }

    public FlowNode<D> parent() {
        return parent;
    }

    public String parentId() {
        return parent == null ? null : parent.id;
    }

    public List<FlowNode<D>> children() {
        return children;
    }

    public boolean hasChildren() {
        return !children.isEmpty();
    }

    /**
     * 日志用的展示名：{@code id(label)}
     */
    public String display() {
        return label.equals(id) ? id : id + "(" + label + ")";
    }

    /**
     * 构建入口。子节点用 {@link Builder#child(Builder)} 挂，最终由 {@link Flow.Builder#build()} 统一建树。
     */
    public static <D> Builder<D> node(final String id) {
        return new Builder<>(id);
    }

    public static final class Builder<D> {

        private final String id;
        private final List<Builder<D>> children = new ArrayList<>();
        private String label;
        private D data;
        private NodeAction<D> action;
        private boolean terminate;

        private Builder(final String id) {
            this.id = id;
        }

        public Builder<D> label(final String label) {
            this.label = label;
            return this;
        }

        public Builder<D> data(final D data) {
            this.data = data;
            return this;
        }

        public Builder<D> action(final NodeAction<D> action) {
            this.action = action;
            return this;
        }

        public Builder<D> terminate() {
            this.terminate = true;
            return this;
        }

        public Builder<D> child(final Builder<D> child) {
            this.children.add(child);
            return this;
        }

        /**
         * 递归建树，同时把 id 登记进索引。
         * <p>
         * 先建父节点再建子节点，保证子节点拿到的 parent 引用就是索引里那一个实例；
         * 重复 id / 缺 action 在构建期直接失败，不留到线上才暴露。
         */
        FlowNode<D> build(final FlowNode<D> parent, final Map<String, FlowNode<D>> index) {
            if (StringUtils.isBlank(id)) {
                throw new IllegalArgumentException("节点 id 不能为空");
            }
            if (action == null) {
                throw new IllegalArgumentException("节点必须定义 action: " + id);
            }
            if (index.containsKey(id)) {
                throw new IllegalArgumentException("节点 id 重复: " + id);
            }

            FlowNode<D> node = new FlowNode<>(this, parent);
            index.put(id, node);

            List<FlowNode<D>> built = new ArrayList<>(children.size());
            for (Builder<D> child : children) {
                built.add(child.build(node, index));
            }
            node.children = List.copyOf(built);
            return node;
        }
    }
}
