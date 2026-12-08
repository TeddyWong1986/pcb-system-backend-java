package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code ContactArchiveResult}：联系人归档结果（契约 required：id/stoppedTasks）。
 *
 * <p>{@code stoppedTasks} 在 M1 恒为 0：邮件任务模块尚未落地，没有可停止的进行中任务。
 * 字段必须出现（前端按它提示「已停止 N 个任务」），所以这里是真实值而不是省略。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ContactArchiveResultDto {

    private final String id;
    private final int stoppedTasks;

    public ContactArchiveResultDto(String id, int stoppedTasks) {
        this.id = id;
        this.stoppedTasks = stoppedTasks;
    }

    public String getId() {
        return id;
    }

    public int getStoppedTasks() {
        return stoppedTasks;
    }
}
