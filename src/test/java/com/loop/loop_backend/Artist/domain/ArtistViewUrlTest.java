package com.loop.loop_backend.Artist.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ArtistViewUrlTest {

    private static Artist linked(String viewUrl) {
        Artist artist = Artist.builder().name("YOASOBI").nationality(Nationality.JP).build();
        artist.linkItunes(1487914000L, viewUrl, "YOASOBI");
        return artist;
    }

    @Test
    @DisplayName("JP 스토어 Apple Music 주소는 KR 스토어 주소로 바꿔서 돌려준다")
    void getArtistViewUrl_WithJpStoreUrl_ReturnsKrStoreUrl() {
        Artist artist = linked("https://music.apple.com/jp/artist/yoasobi/1487914000?uo=4");

        assertThat(artist.getArtistViewUrl()).isEqualTo("https://music.apple.com/kr/artist/yoasobi/1487914000?uo=4");
    }

    @Test
    @DisplayName("iTunes에 연결하지 않은 아티스트는 null을 돌려준다")
    void getArtistViewUrl_WhenNotLinked_ReturnsNull() {
        Artist artist = Artist.builder().name("YOASOBI").nationality(Nationality.JP).build();

        assertThat(artist.getArtistViewUrl()).isNull();
    }
}
