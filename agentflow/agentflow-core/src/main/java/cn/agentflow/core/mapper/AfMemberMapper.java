package cn.agentflow.core.mapper;

import cn.agentflow.core.entity.AfMember;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AfMemberMapper {

    @Select("SELECT * FROM af_member ORDER BY id ASC")
    List<AfMember> findAll();

    @Select("SELECT * FROM af_member WHERE id = #{id}")
    AfMember findById(@Param("id") Long id);

    @Select("SELECT * FROM af_member WHERE username = #{username}")
    AfMember findByUsername(@Param("username") String username);
}
