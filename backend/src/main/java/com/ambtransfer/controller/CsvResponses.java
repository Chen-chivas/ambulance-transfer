package com.ambtransfer.controller;

import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * CSV 下载响应的统一构造。
 *
 * <p>关键点：**必须带 UTF-8 BOM**。Excel 在中文 Windows 上打开无 BOM 的 UTF-8 CSV
 * 时会按 GBK 解码，中文列名与地址会全部变成乱码。
 */
public final class CsvResponses {
    private CsvResponses() {}

    public static ResponseEntity<byte[]> download(String csv, String filename) {
        byte[] payload = csv.getBytes(StandardCharsets.UTF_8);
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = new byte[bom.length + payload.length];
        System.arraycopy(bom, 0, body, 0, bom.length);
        System.arraycopy(payload, 0, body, bom.length, payload.length);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setCacheControl("no-store");
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
