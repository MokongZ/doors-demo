package com.eda.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ExtractionScope：scopeKey 编解码与视图范围归一（Module / Module#View 两种模式）。 */
class ExtractionScopeTest {

    @Test
    @DisplayName("整模块模式：scopeKey 即 modulePath")
    void testScopeKey_ModuleMode_IsModulePath() {
        ExtractionScope scope = ExtractionScope.doorsModule("/P/F/需求模块");

        assertThat(scope.modulePath()).isEqualTo("/P/F/需求模块");
        assertThat(scope.viewName()).isNull();
        assertThat(scope.hasView()).isFalse();
        assertThat(scope.scopeKey()).isEqualTo("/P/F/需求模块");
    }

    @Test
    @DisplayName("视图模式：scopeKey = modulePath#viewName")
    void testScopeKey_ViewMode_AppendsView() {
        ExtractionScope scope = ExtractionScope.doorsModuleView("/P/F/需求模块", "System Requirements");

        assertThat(scope.viewName()).isEqualTo("System Requirements");
        assertThat(scope.hasView()).isTrue();
        assertThat(scope.scopeKey()).isEqualTo("/P/F/需求模块#System Requirements");
    }

    @Test
    @DisplayName("fromScopeKey 往返：模块模式与视图模式均能还原")
    void testFromScopeKey_RoundTrip_ModuleAndView() {
        ExtractionScope module = ExtractionScope.doorsModule("/P/F/M");
        ExtractionScope backModule = ExtractionScope.fromScopeKey(module.scopeKey());
        assertThat(backModule.modulePath()).isEqualTo("/P/F/M");
        assertThat(backModule.hasView()).isFalse();
        assertThat(backModule.scopeKey()).isEqualTo(module.scopeKey());

        ExtractionScope view = ExtractionScope.doorsModuleView("/P/F/M", "V1");
        ExtractionScope backView = ExtractionScope.fromScopeKey(view.scopeKey());
        assertThat(backView.modulePath()).isEqualTo("/P/F/M");
        assertThat(backView.viewName()).isEqualTo("V1");
        assertThat(backView.scopeKey()).isEqualTo(view.scopeKey());
    }

    @Test
    @DisplayName("fromScopeKey：视图名含 # 时按首个 # 切分，其余整体作为视图名")
    void testFromScopeKey_SplitsAtFirstHash_WhenViewContainsHash() {
        ExtractionScope scope = ExtractionScope.doorsModuleView("/P/F/M", "view#with#hash");

        assertThat(scope.scopeKey()).isEqualTo("/P/F/M#view#with#hash");

        ExtractionScope parsed = ExtractionScope.fromScopeKey(scope.scopeKey());
        assertThat(parsed.modulePath()).isEqualTo("/P/F/M");
        assertThat(parsed.viewName()).isEqualTo("view#with#hash");
        assertThat(parsed.scopeKey()).isEqualTo(scope.scopeKey());
    }

    @Test
    @DisplayName("视图名空白/null 归一为整模块模式")
    void testConstructor_NormalizesBlankView_ToNull() {
        assertThat(new ExtractionScope("/P/F/M", (String) null, false).hasView()).isFalse();
        assertThat(new ExtractionScope("/P/F/M", "   ", false).hasView()).isFalse();
        assertThat(new ExtractionScope("/P/F/M", " ", false).scopeKey()).isEqualTo("/P/F/M");
    }

    @Test
    @DisplayName("includeDeleted 参与 attributes 但不参与 scopeKey")
    void testIncludeDeleted_NotPartOfScopeKey() {
        ExtractionScope plain = new ExtractionScope("/P/F/M", false);
        ExtractionScope withDeleted = new ExtractionScope("/P/F/M", true);

        assertThat(plain.scopeKey()).isEqualTo(withDeleted.scopeKey());
        assertThat(withDeleted.attributes()).containsEntry("includeDeleted", true);
        assertThat(withDeleted.attributes()).containsEntry("viewName", null);
    }

    @Test
    @DisplayName("modulePath 为 null 时快速失败")
    void testConstructor_NullModulePath_Throws() {
        assertThatThrownBy(() -> new ExtractionScope(null, false))
                .isInstanceOf(NullPointerException.class);
    }
}
