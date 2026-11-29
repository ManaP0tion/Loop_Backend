package com.loop.loop_backend.Artist.domain;

import com.loop.loop_backend.common.util.WebUrls;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "artists")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Builder
@AllArgsConstructor
public class Artist {

    private static final int PRODUCT_TITLE_MAX_LENGTH = 255; // artist_products.title 길이

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "base_name", length = 100)
    private String baseName;

    @Column(name = "name_ko", length = 200)
    private String nameKo;

    @Column(name = "name_alias", length = 200)
    private String nameAlias;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "auto_fetch_concerts", nullable = false)
    private boolean autoFetchConcerts;

    // 국적. 모르면 null(관리자가 나중에 채운다)
    @Enumerated(EnumType.STRING)
    @Column(name = "nationality", length = 30)
    private Nationality nationality;

    // iTunes 연결 정보 (AD-03). 연결된 아티스트만 곡 불러오기 가능
    @Column(name = "itunes_artist_id")
    private Long itunesArtistId;

    // iTunes를 JP 스토어로 조회해서 music.apple.com/jp/... 로 저장된다. 국내 이용자용이라 KR 스토어로 바꿔서 내보낸다
    @Column(name = "artist_view_url", length = 500)
    private String artistViewUrl;

    public String getArtistViewUrl() {
        return artistViewUrl == null ? null : artistViewUrl.replace("music.apple.com/jp/", "music.apple.com/kr/");
    }

    // 연결한 iTunes 아티스트 이름. 관리자가 맞는 아티스트인지 확인하는 용도(이 필드 추가 전에 연결한 건 null)
    @Column(name = "itunes_artist_name", length = 200)
    private String itunesArtistName;

    // true = 일괄 자동 연결로 검색 1순위 후보가 붙었고 관리자 확인 전. 관리자가 연결(PUT)하면 false
    @Column(name = "itunes_auto_linked", nullable = false)
    private boolean itunesAutoLinked;

    // 공식 SNS·홈페이지 (관리자 수기 입력). 공연 상세에 노출. http/https 주소만.
    @Column(name = "instagram_url", length = 500)
    private String instagramUrl;

    @Column(name = "x_url", length = 500)
    private String xUrl;

    @Column(name = "homepage_url", length = 500)
    private String homepageUrl;

    /** 관련 상품(CDJapan 어필리에이트 등). 입력한 순서대로 이 아티스트의 공연 상세에 보인다. 0개면 상품 섹션을 그리지 않는다. */
    @ElementCollection
    @CollectionTable(name = "artist_products", joinColumns = @JoinColumn(name = "artist_id"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    @OrderColumn(name = "display_order")
    @Builder.Default
    private List<ArtistProduct> products = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public void update(String name, String baseName, String nameKo, String nameAlias,
                       String imageUrl, Nationality nationality) {
        this.name = name;
        this.baseName = baseName;
        this.nameKo = nameKo;
        this.nameAlias = nameAlias;
        this.imageUrl = imageUrl;
        this.nationality = nationality;
    }

    public void updateAutoFetch(boolean autoFetchConcerts) {
        this.autoFetchConcerts = autoFetchConcerts;
    }

    /** 공식 링크 전체 교체. 빈 값은 비우고, http/https 주소가 아니면 400. */
    public void changeLinks(String instagramUrl, String xUrl, String homepageUrl) {
        this.instagramUrl = WebUrls.normalize(instagramUrl);
        this.xUrl = WebUrls.normalize(xUrl);
        this.homepageUrl = WebUrls.normalize(homepageUrl);
    }

    /**
     * 상품 목록 통째로 교체(입력 순서 유지). 링크·이미지 주소는 필수, http/https 주소만(아니면 400).
     * 상품명은 앞뒤 공백을 지우고 빈 값이면 비운다. 하나라도 잘못되면 기존 목록을 그대로 둔다.
     */
    public void replaceProducts(List<ArtistProduct> products) {
        List<ArtistProduct> cleaned = new ArrayList<>();
        for (ArtistProduct p : products == null ? List.<ArtistProduct>of() : products) {
            cleaned.add(cleanProduct(p));
        }
        this.products.clear();
        this.products.addAll(cleaned);
    }

    /** 상품 하나를 맨 뒤에 추가한다. 규칙은 replaceProducts와 같다. */
    public void addProduct(ArtistProduct product) {
        this.products.add(cleanProduct(product));
    }

    private static ArtistProduct cleanProduct(ArtistProduct p) {
        String linkUrl = WebUrls.normalize(p.getLinkUrl());
        String imageUrl = WebUrls.normalize(p.getImageUrl());
        if (linkUrl == null || imageUrl == null) {
            throw new IllegalArgumentException("상품 링크와 이미지 주소는 비울 수 없다");
        }
        String title = (p.getTitle() == null || p.getTitle().isBlank()) ? null : p.getTitle().trim();
        if (title != null && title.length() > PRODUCT_TITLE_MAX_LENGTH) {
            throw new IllegalArgumentException("상품명은 " + PRODUCT_TITLE_MAX_LENGTH + "자까지 입력할 수 있다");
        }
        return new ArtistProduct(title, linkUrl, imageUrl);
    }

    /** 관리자가 고른(확인한) 연결 */
    public void linkItunes(Long itunesArtistId, String artistViewUrl, String itunesArtistName) {
        this.itunesArtistId = itunesArtistId;
        this.artistViewUrl = artistViewUrl;
        this.itunesArtistName = itunesArtistName;
        this.itunesAutoLinked = false;
    }
}
