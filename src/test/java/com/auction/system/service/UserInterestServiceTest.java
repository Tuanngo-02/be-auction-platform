package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.domain.Category;
import com.auction.system.domain.User;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.PersonalConfigService.PersonalConfig;
import com.auction.system.service.UserInterestEmbeddingService.InterestsChangedEvent;
import com.auction.system.service.dto.InterestsDTO;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class UserInterestServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T04:35:00Z");

    @Mock
    private UserRepository userRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private PersonalConfigService configService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private CacheManager cacheManager;

    private final User user = new User();
    private UserInterestService service;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("bidder", "x", List.of()));
        user.setId(7L);
        user.setLogin("bidder");
        service = new UserInterestService(userRepository, categoryRepository, configService, eventPublisher, cacheManager);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(userRepository.findOneByLogin("bidder")).thenReturn(Optional.of(user));
        lenient().when(configService.getConfig()).thenReturn(PersonalConfig.defaults());
        // Danh mục 1..12 tồn tại.
        lenient()
            .when(categoryRepository.findAllById(anyIterable()))
            .thenAnswer(inv -> {
                List<Category> found = new ArrayList<>();
                ((Iterable<Long>) inv.getArgument(0)).forEach(id -> {
                    if (id >= 1 && id <= 12) {
                        Category c = new Category();
                        c.setId(id);
                        found.add(c);
                    }
                });
                return found;
            });
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void saveStoresCompactJsonAndTriggersEmbedding() {
        InterestsDTO result = service.saveMine(new InterestsDTO(List.of(1L, 4L, 1L), "  đồng hồ   cơ cổ ", null));

        assertThat(result.getStatus()).isEqualTo(InterestsDTO.STATUS_DONE);
        assertThat(result.getCategoryIds()).containsExactly(1L, 4L);
        assertThat(result.getKeywords()).isEqualTo("đồng hồ cơ cổ");
        assertThat(user.getInterests()).isEqualTo(
            "{\"categoryIds\":[1,4],\"keywords\":\"đồng hồ cơ cổ\",\"status\":\"DONE\",\"updatedAt\":\"2026-12-06T04:35:00Z\"}"
        );
        verify(userRepository).save(user);
        verify(eventPublisher).publishEvent(new InterestsChangedEvent(7L));
    }

    @Test
    void rejectsZeroOrTooManyCategories() {
        assertThatThrownBy(() -> service.saveMine(new InterestsDTO(List.of(), null, null)))
            .isInstanceOf(BadRequestServiceException.class)
            .extracting("errorKey")
            .isEqualTo("invalidcategorycount");
        assertThatThrownBy(() -> service.saveMine(new InterestsDTO(List.of(1L, 2L, 3L, 4L, 5L, 6L), null, null)))
            .extracting("errorKey")
            .isEqualTo("invalidcategorycount");
        verify(userRepository, never()).save(any());
    }

    @Test
    void rejectsUnknownCategory() {
        assertThatThrownBy(() -> service.saveMine(new InterestsDTO(List.of(1L, 999L), null, null)))
            .extracting("errorKey")
            .isEqualTo("categorynotfound");
    }

    @Test
    void rejectsTooLongKeywords() {
        assertThatThrownBy(() -> service.saveMine(new InterestsDTO(List.of(1L), "a".repeat(201), null)))
            .extracting("errorKey")
            .isEqualTo("keywordstoolong");
        assertThat(service.saveMine(new InterestsDTO(List.of(1L), "a".repeat(200), null)).getKeywords()).hasSize(200);
    }

    @Test
    void skipMarksSkippedSoOnboardingIsNotShownAgain() {
        assertThat(user.getInterests()).isNull();

        InterestsDTO result = service.skip();

        assertThat(result.getStatus()).isEqualTo(InterestsDTO.STATUS_SKIPPED);
        // UserProfileService: needsInterestOnboarding = (interests == null) → false sau khi bỏ qua.
        assertThat(user.getInterests()).isEqualTo("{\"status\":\"SKIPPED\",\"updatedAt\":\"2026-12-06T04:35:00Z\"}");
        verify(eventPublisher).publishEvent(new InterestsChangedEvent(7L));
    }

    @Test
    void editingInterestsTriggersEmbeddingAgain() {
        service.saveMine(new InterestsDTO(List.of(1L), "đồng hồ", null));
        service.saveMine(new InterestsDTO(List.of(2L), "gốm", null));

        verify(eventPublisher, times(2)).publishEvent(new InterestsChangedEvent(7L));
        assertThat(service.getMine().getCategoryIds()).containsExactly(2L);
    }
}
