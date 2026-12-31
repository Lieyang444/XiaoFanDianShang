package com.xiaofandianshang.mall.entity;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * 文章实体：authorId/title/content(Markdown)/coverImage/tags(JSON)/status(draft|published)。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@SuperBuilder
@NoArgsConstructor
public class PostEntity extends BaseEntity {

    private Long authorId;
    private String title;
    /**
     * Markdown 正文。
     */
    private String content;
    /**
     * 封面地址（https://）。
     */
    private String coverImage;
    /**
     * 标签数组的 JSON 字符串（数据库 JSON 列）。
     */
    private String tags;
    /**
     * draft=草稿 published=已发布。
     */
    private String status;
}
