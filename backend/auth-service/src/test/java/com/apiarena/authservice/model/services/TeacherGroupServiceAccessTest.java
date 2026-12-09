package com.apiarena.authservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.apiarena.authservice.exception.ApiException;
import com.apiarena.authservice.model.dto.CreateGroupRequest;
import com.apiarena.authservice.model.entities.TeacherGroup;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.repository.TeacherGroupMemberRepository;
import com.apiarena.authservice.repository.TeacherGroupRepository;
import com.apiarena.authservice.repository.UserRepository;

/** Denied group actions answer 403 with a code, not a 500 from an unmapped SecurityException. */
@ExtendWith(MockitoExtension.class)
class TeacherGroupServiceAccessTest {

    private static final long GROUP_ID = 10L;
    private static final long PRIMARY_ID = 1L;
    private static final long CO_TEACHER_ID = 2L;
    private static final long OTHER_TEACHER_ID = 3L;

    @Mock TeacherGroupRepository groupRepository;
    @Mock TeacherGroupMemberRepository memberRepository;
    @Mock UserRepository userRepository;
    @InjectMocks TeacherGroupService service;

    @BeforeEach
    void setUp() {
        TeacherGroup group = new TeacherGroup();
        group.setId(GROUP_ID);
        group.setName("Group");
        group.setTeacher(teacher(PRIMARY_ID));
        group.setCoTeacher(teacher(CO_TEACHER_ID));
        when(groupRepository.findById(GROUP_ID)).thenReturn(Optional.of(group));
    }

    @Test
    void updateGroup_byTeacherOutsideTheGroup_isForbidden() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.updateGroup(GROUP_ID, new CreateGroupRequest(), OTHER_TEACHER_ID));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("GROUP_NOT_YOURS", ex.getCode());
        verify(groupRepository, never()).save(any());
    }

    @Test
    void deleteGroup_byCoTeacher_isForbidden() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.deleteGroup(GROUP_ID, CO_TEACHER_ID));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("GROUP_PRIMARY_TEACHER_ONLY", ex.getCode());
        verify(groupRepository, never()).delete(any());
    }

    @Test
    void deleteGroup_byPrimaryTeacher_deletesIt() {
        service.deleteGroup(GROUP_ID, PRIMARY_ID);

        verify(groupRepository).delete(any(TeacherGroup.class));
    }

    private static User teacher(long id) {
        User user = new User();
        user.setId(id);
        user.setRole(User.Role.TEACHER);
        return user;
    }
}
