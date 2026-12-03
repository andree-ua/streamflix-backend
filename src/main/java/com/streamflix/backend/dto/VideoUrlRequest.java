package com.streamflix.backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class VideoUrlRequest {

    @JsonAlias("video_url")
    @Pattern(
            regexp = "^$|^https?://.+$",
            message = "videoUrl debe comenzar con http:// o https://"
    )
    @Size(max = 2048, message = "videoUrl no puede superar los 2048 caracteres")
    private String videoUrl;
}
