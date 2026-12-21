package com.eda.connector.doors.oslc;

import static org.assertj.core.api.Assertions.assertThat;

import com.eda.config.OslcProperties;
import com.eda.domain.model.ExternalLink;
import com.eda.domain.model.ExternalResource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** OSLC 资源 → ExternalResource 映射：主字段、属性归集、链接、兜底策略。 */
class OslcResourceMapperTest {

    private final OslcResourceMapper mapper = new OslcResourceMapper(OslcProperties.defaults());

    private static OslcResource resource(
            String about, Map<String, List<String>> literals, Map<String, List<String>> references) {
        return new OslcResource(about, "Requirement", literals, references, Map.of());
    }

    @Test
    @DisplayName("identifier/title/description 映射到主字段，其余字面量进 attributes")
    void testMap_MapsMainFieldsAndKeepsOtherAttributes() {
        ExternalResource e =
                mapper.map(
                        resource(
                                "http://doors/object/1001",
                                Map.of(
                                        "identifier", List.of("1001"),
                                        "title", List.of("整车速度告警"),
                                        "description", List.of("车速超过 60km/h 时告警。"),
                                        "Priority", List.of("High"),
                                        "SafetyLevel", List.of("ASIL-B")),
                                Map.of()));

        assertThat(e.externalId()).isEqualTo("1001");
        assertThat(e.absoluteNumber()).isEqualTo(1001L);
        assertThat(e.heading()).isEqualTo("整车速度告警");
        assertThat(e.text()).isEqualTo("车速超过 60km/h 时告警。");
        assertThat(e.attributes()).containsOnlyKeys("Priority", "SafetyLevel");
        assertThat(e.attributes()).containsEntry("Priority", "High");
    }

    @Test
    @DisplayName("对象属性引用转成出链：relationType=属性名，absNo 取 URI 尾部数字")
    void testMap_ReferencesBecomeOutLinks() {
        ExternalResource e =
                mapper.map(
                        resource(
                                "http://doors/object/1002",
                                Map.of("identifier", List.of("1002")),
                                Map.of(
                                        "implementedBy", List.of("http://doors/object/2001"),
                                        "type", List.of("http://open-services.net/ns/rm#Requirement"))));

        assertThat(e.outLinks()).hasSize(1);
        ExternalLink link = e.outLinks().get(0);
        assertThat(link.absNo()).isEqualTo(2001L);
        assertThat(link.relationType()).isEqualTo("implementedBy");
        assertThat(link.module()).isEqualTo("http://doors");
        // 记账引用（type）不进链接
        assertThat(e.outLinks()).noneMatch(l -> "type".equals(l.relationType()));
    }

    @Test
    @DisplayName("指向自身的引用被忽略（避免自环）")
    void testMap_SelfReferenceIgnored() {
        ExternalResource e =
                mapper.map(
                        resource(
                                "http://doors/object/1003",
                                Map.of("identifier", List.of("1003")),
                                Map.of("related", List.of("http://doors/object/1003"))));

        assertThat(e.outLinks()).isEmpty();
    }

    @Test
    @DisplayName("identifier 非数字时用 URI 尾段；仍非数字则退化为递增序号（保证 diff 排序键可用）")
    void testMap_NonNumericIdentifier_FallsBackToSequence() {
        OslcResourceMapper fresh = new OslcResourceMapper(OslcProperties.defaults());

        ExternalResource first =
                fresh.map(resource("http://doors/object/abc", Map.of(), Map.of()));
        ExternalResource second =
                fresh.map(resource("http://doors/object/def", Map.of(), Map.of()));

        assertThat(first.externalId()).isEqualTo("abc");
        assertThat(first.absoluteNumber()).isEqualTo(1L);
        assertThat(second.absoluteNumber()).isEqualTo(2L);
    }

    @Test
    @DisplayName("linkUriFilter 只保留命中片段的链接")
    void testMap_LinkUriFilter_DropsNonMatchingReferences() {
        OslcProperties filtered =
                new OslcProperties(
                        "http://doors/dwa/rm", null, null, null, null, null, 50, 0, 0, null, false,
                        null, null, null, null, null, "/requirement/");
        OslcResourceMapper m = new OslcResourceMapper(filtered);

        ExternalResource e =
                m.map(
                        resource(
                                "http://doors/dwa/rm/object/1004",
                                Map.of("identifier", List.of("1004")),
                                Map.of(
                                        "satisfies", List.of("http://doors/dwa/rm/requirement/2001"),
                                        "noise", List.of("http://doors/dwa/rm/other/9999"))));

        assertThat(e.outLinks()).hasSize(1);
        assertThat(e.outLinks().get(0).absNo()).isEqualTo(2001L);
    }

    @Test
    @DisplayName("parent 缺失时 parentExternalId 为空串（不臆造层级）")
    void testMap_NoParent_LeavesEmptyParentId() {
        ExternalResource e =
                mapper.map(resource("http://doors/object/1005", Map.of("identifier", List.of("1005")), Map.of()));

        assertThat(e.parentExternalId()).isEmpty();
        assertThat(e.parentInScope()).isTrue();
        assertThat(e.deleted()).isFalse();
        assertThat(e.inLinks()).isEmpty();
    }
}
