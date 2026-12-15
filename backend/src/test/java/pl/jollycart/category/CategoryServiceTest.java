package pl.jollycart.category;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository categoryRepository;

    private CategoryService categoryService;

    @BeforeEach
    void setUp() {
        categoryService = new CategoryService(categoryRepository);
    }

    private static Category category(String name) {
        Category c = new Category();
        c.setName(name);
        return c;
    }

    @Test
    void shouldReturnCategoriesSortedByName() {
        List<Category> sorted = List.of(category("Moda"), category("Praca"));
        when(categoryRepository.findAllByOrderByNameAsc()).thenReturn(sorted);

        List<Category> result = categoryService.getAllCategories();

        assertEquals(sorted, result);
    }

    @Test
    void shouldCreateAllInitialCategoriesWhenDatabaseIsEmpty() {
        when(categoryRepository.existsByName(anyString())).thenReturn(false);

        categoryService.createInitialCategories();

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository, times(9)).save(captor.capture());

        List<String> names = captor.getAllValues().stream().map(Category::getName).toList();
        assertTrue(names.contains("Elektronika"));
        assertTrue(names.contains("Praca"));
        assertTrue(names.contains("Inne"));
    }

    @Test
    void shouldNotCreateCategoryThatAlreadyExists() {
        when(categoryRepository.existsByName(anyString())).thenReturn(false);
        when(categoryRepository.existsByName("Moda")).thenReturn(true);

        categoryService.createInitialCategories();

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository, times(8)).save(captor.capture());
        assertTrue(captor.getAllValues().stream().noneMatch(c -> "Moda".equals(c.getName())));
    }

    @Test
    void shouldBeIdempotentWhenAllCategoriesExist() {
        when(categoryRepository.existsByName(anyString())).thenReturn(true);

        categoryService.createInitialCategories();

        verify(categoryRepository, never()).save(any(Category.class));
    }
}
