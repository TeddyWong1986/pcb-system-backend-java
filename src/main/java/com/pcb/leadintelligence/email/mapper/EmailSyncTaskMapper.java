package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailSyncTask;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 同步台账 Mapper（email_sync_tasks，迁移 V22）。
 *
 * <p>{@code "new"} 列名加双引号引用；插入/更新都用显式 SQL，避免实体字段名与保留字冲突。
 */
@Mapper
public interface EmailSyncTaskMapper extends BaseMapper<EmailSyncTask> {

    @Insert("""
            INSERT INTO email_sync_tasks
                (id, owner_id, account_id, status, folder, from_uid,
                 found, "new", matched, unmatched, auto, bounces, duplicates,
                 error, started_at, finished_at)
            VALUES
                (#{task.id}, #{task.ownerId}, #{task.accountId}, #{task.status}, #{task.folder},
                 #{task.fromUid}, COALESCE(#{task.found}, 0), COALESCE(#{task.newCount}, 0),
                 COALESCE(#{task.matched}, 0), COALESCE(#{task.unmatched}, 0),
                 COALESCE(#{task.auto}, 0), COALESCE(#{task.bounces}, 0),
                 COALESCE(#{task.duplicates}, 0), #{task.error}, now(), NULL)
            """)
    int insertTask(@Param("task") EmailSyncTask task);

    /** 收尾：状态 + 计数 + 错误 + 结束时间（同步是同步执行，结束即终态）。 */
    @Update("""
            UPDATE email_sync_tasks
               SET status = #{task.status}, from_uid = #{task.fromUid},
                   found = #{task.found}, "new" = #{task.newCount},
                   matched = #{task.matched}, unmatched = #{task.unmatched},
                   auto = #{task.auto}, bounces = #{task.bounces},
                   duplicates = #{task.duplicates}, error = #{task.error},
                   finished_at = now()
             WHERE id = #{task.id} AND owner_id = #{task.ownerId}
            """)
    int finish(@Param("task") EmailSyncTask task);

    @Select("""
            SELECT id, owner_id, account_id, status, folder, from_uid,
                   found, "new" AS new_count, matched, unmatched, auto, bounces, duplicates,
                   error, started_at, finished_at
              FROM email_sync_tasks
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailSyncTask findById(@Param("ownerId") long ownerId, @Param("id") long id);
}
