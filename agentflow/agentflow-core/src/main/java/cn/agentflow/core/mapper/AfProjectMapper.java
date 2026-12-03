package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfProject;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AfProjectMapper {

    @Select("SELECT * FROM af_project ORDER BY id ASC")
    List<AfProject> findAll();

    @Select("SELECT * FROM af_project WHERE id = #{id}")
    AfProject findById(@Param("id") Long id);

    /**
     * Project-level row lock used to serialize DAG topology edits (preventing concurrent A->B / B->A write-skew cycles)
     * and task trigger checks within a project.
     */
    @Select("SELECT * FROM af_project WHERE id = #{id} FOR UPDATE")
    AfProject lockByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM af_project WHERE name = #{name}")
    AfProject findByName(@Param("name") String name);

    @Insert("INSERT INTO af_project (name, description, repo_path, default_branch, sandbox_image, max_concurrent_runs, daily_token_limit) " +
            "VALUES (#{name}, #{description}, #{repoPath}, #{defaultBranch}, #{sandboxImage}, #{maxConcurrentRuns}, #{dailyTokenLimit})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AfProject project);
}
