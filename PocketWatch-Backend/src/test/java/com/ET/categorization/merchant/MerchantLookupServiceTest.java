package com.ET.categorization.merchant;

import com.ET.categorization.dto.CategorizationResult;
import com.ET.categorization.dto.CategorizationSource;
import com.ET.categorization.normalization.MerchantNameNormalizer;
import com.ET.category.entity.Category;
import com.ET.category.repository.CategoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MerchantLookupServiceTest {

    @Mock private MerchantRepository merchantRepository;
    @Mock private MerchantAliasRepository aliasRepository;
    @Mock private CategoryRepository categoryRepository;

    private MerchantLookupService service;

    @BeforeEach
    void setUp() {
        service = new MerchantLookupService(new MerchantNameNormalizer(), merchantRepository,
                aliasRepository, categoryRepository);
    }

    private static Merchant merchant(boolean userDefined) {
        return Merchant.builder()
                .id(10L).normalizedName("SWIGGY").displayName("Swiggy")
                .categoryId(1L).confidence(userDefined ? 100 : 99).userDefined(userDefined)
                .build();
    }

    @Test
    void shouldFindKnownMerchantByNormalizedName() {
        when(merchantRepository.findByNormalizedName("SWIGGY")).thenReturn(Optional.of(merchant(false)));
        when(categoryRepository.findById(1L))
                .thenReturn(Optional.of(Category.builder().id(1L).name("Food & Dining").build()));

        Optional<CategorizationResult> result = service.lookup("swiggy.");

        assertThat(result).isPresent();
        assertThat(result.get().merchantId()).isEqualTo(10L);
        assertThat(result.get().categoryName()).isEqualTo("Food & Dining");
        assertThat(result.get().source()).isEqualTo(CategorizationSource.MERCHANT_DB);
        assertThat(result.get().confidence()).isEqualTo(99);
        assertThat(result.get().reason()).isEqualTo("Known merchant 'Swiggy'");
    }

    @Test
    void shouldFindMerchantThroughAlias() {
        when(merchantRepository.findByNormalizedName("SWIGGYINSTAMART")).thenReturn(Optional.empty());
        when(aliasRepository.findByAlias("SWIGGYINSTAMART")).thenReturn(Optional.of(
                MerchantAlias.builder().alias("SWIGGYINSTAMART").merchant(merchant(false)).build()));
        when(categoryRepository.findById(1L)).thenReturn(Optional.empty());

        Optional<CategorizationResult> result = service.lookup("Swiggy Instamart");

        assertThat(result).isPresent();
        assertThat(result.get().merchantId()).isEqualTo(10L);
        assertThat(result.get().categoryName()).isEqualTo("Other");
    }

    @Test
    void shouldReportUserDefinedMerchantAsUserOverride() {
        when(merchantRepository.findByNormalizedName("SWIGGY")).thenReturn(Optional.of(merchant(true)));
        when(categoryRepository.findById(1L))
                .thenReturn(Optional.of(Category.builder().id(1L).name("Food & Dining").build()));

        Optional<CategorizationResult> result = service.lookup("Swiggy");

        assertThat(result).isPresent();
        assertThat(result.get().source()).isEqualTo(CategorizationSource.USER_OVERRIDE);
        assertThat(result.get().confidence()).isEqualTo(100);
    }

    @Test
    void shouldReturnEmptyForUnknownMerchant() {
        when(merchantRepository.findByNormalizedName("UNKNOWNSHOP")).thenReturn(Optional.empty());
        when(aliasRepository.findByAlias("UNKNOWNSHOP")).thenReturn(Optional.empty());

        assertThat(service.lookup("Unknown Shop")).isEmpty();
    }

    @Test
    void shouldSkipLookupForBlankOrSymbolOnlyNames() {
        assertThat(service.lookup(null)).isEmpty();
        assertThat(service.lookup("  ")).isEmpty();
        assertThat(service.lookup("---")).isEmpty();
        verifyNoInteractions(merchantRepository, aliasRepository);
    }

    @Test
    void shouldReuseExistingMerchantInsteadOfCreatingDuplicate() {
        when(merchantRepository.findByNormalizedName("SWIGGY")).thenReturn(Optional.of(merchant(false)));

        assertThat(service.findOrCreateMerchant("Swiggy", 1L, 95)).isEqualTo(10L);
        verify(merchantRepository, never()).save(any());
    }

    @Test
    void shouldLearnNewMerchant() {
        when(merchantRepository.findByNormalizedName("BLUETOKAI")).thenReturn(Optional.empty());
        when(aliasRepository.findByAlias("BLUETOKAI")).thenReturn(Optional.empty());
        when(merchantRepository.save(any(Merchant.class))).thenAnswer(inv -> {
            Merchant m = inv.getArgument(0);
            m.setId(77L);
            return m;
        });

        Long id = service.findOrCreateMerchant("  Blue Tokai ", 1L, 80);

        assertThat(id).isEqualTo(77L);
        ArgumentCaptor<Merchant> captor = ArgumentCaptor.forClass(Merchant.class);
        verify(merchantRepository).save(captor.capture());
        assertThat(captor.getValue().getNormalizedName()).isEqualTo("BLUETOKAI");
        assertThat(captor.getValue().getDisplayName()).isEqualTo("Blue Tokai");
        assertThat(captor.getValue().getConfidence()).isEqualTo(80);
        assertThat(captor.getValue().isUserDefined()).isFalse();
    }

    @Test
    void shouldNotCreateMerchantWithoutCategory() {
        assertThat(service.findOrCreateMerchant("Blue Tokai", null, 80)).isNull();
        verifyNoInteractions(merchantRepository);
    }

    @Test
    void shouldApplyManualCategoryOverrideToExistingMerchant() {
        Merchant existing = merchant(false);
        when(merchantRepository.findByNormalizedName("SWIGGY")).thenReturn(Optional.of(existing));

        service.recordUserOverride("Swiggy", 9L);

        assertThat(existing.getCategoryId()).isEqualTo(9L);
        assertThat(existing.getConfidence()).isEqualTo(CategorizationResult.USER_OVERRIDE_CONFIDENCE);
        assertThat(existing.isUserDefined()).isTrue();
        verify(merchantRepository).save(existing);
    }

    @Test
    void shouldCreateUserDefinedMerchantOnOverrideOfUnknownMerchant() {
        when(merchantRepository.findByNormalizedName("LOCALKIRANA")).thenReturn(Optional.empty());

        service.recordUserOverride("Local Kirana", 4L);

        ArgumentCaptor<Merchant> captor = ArgumentCaptor.forClass(Merchant.class);
        verify(merchantRepository).save(captor.capture());
        assertThat(captor.getValue().getNormalizedName()).isEqualTo("LOCALKIRANA");
        assertThat(captor.getValue().getCategoryId()).isEqualTo(4L);
        assertThat(captor.getValue().isUserDefined()).isTrue();
    }

    @Test
    void shouldAddAliasOnlyWhenNewAndDifferentFromMerchantName() {
        Merchant swiggy = merchant(false);
        when(aliasRepository.findByAlias("BUNDL")).thenReturn(Optional.empty());

        service.addAlias(swiggy, "Swiggy");   // same as merchant -> ignored
        service.addAlias(swiggy, "Bundl");    // new alias -> saved

        ArgumentCaptor<MerchantAlias> captor = ArgumentCaptor.forClass(MerchantAlias.class);
        verify(aliasRepository).save(captor.capture());
        assertThat(captor.getValue().getAlias()).isEqualTo("BUNDL");
        assertThat(captor.getValue().getMerchant()).isSameAs(swiggy);
    }
}
