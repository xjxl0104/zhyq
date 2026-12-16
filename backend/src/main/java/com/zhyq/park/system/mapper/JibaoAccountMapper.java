package com.zhyq.park.system.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 「仅集包」账号查询：没有任何角色，直接授权里有集包管理，除集包管理和“我的建议”外没有别的菜单。
 */
@Mapper
public interface JibaoAccountMapper {

    @Select("""
            SELECT id FROM sys_menu
            WHERE deleted = 0 AND TRIM(LEADING '/' FROM path) = #{path}
            ORDER BY id LIMIT 1
            """)
    Long selectMenuIdByPath(@Param("path") String path);

    @Select("SELECT menu_id FROM sys_user_menu WHERE user_id = #{userId}")
    List<Long> selectMenuIdsByUserId(@Param("userId") Long userId);

    @Select("""
            <script>
            SELECT u.id FROM sys_user u
            WHERE u.deleted = 0
              AND EXISTS (SELECT 1 FROM sys_user_menu j WHERE j.user_id = u.id AND j.menu_id = #{jibaoMenuId})
              AND NOT EXISTS (SELECT 1 FROM sys_user_menu o WHERE o.user_id = u.id
                              AND o.menu_id NOT IN
                              <foreach collection="allowedMenuIds" item="m" open="(" separator="," close=")">#{m}</foreach>)
              AND NOT EXISTS (SELECT 1 FROM sys_user_role r WHERE r.user_id = u.id)
            ORDER BY u.id DESC
            </script>
            """)
    List<Long> selectJibaoOnlyUserIds(@Param("jibaoMenuId") Long jibaoMenuId,
                                      @Param("allowedMenuIds") List<Long> allowedMenuIds);
}
