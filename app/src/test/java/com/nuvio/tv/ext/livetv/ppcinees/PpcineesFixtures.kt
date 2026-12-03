package com.nuvio.tv.ext.livetv.ppcinees

/**
 * Real, byte-exact bodies of two API answers, captured from the live service (2026-12-02)
 * and pasted here unmodified.
 *
 * They are the only trustworthy fixture for the envelope: a body this client re-encrypts itself
 * proves nothing about the server's AES-128-CBC/PKCS5 encoding or its base64 padding. Each one
 * is base64 over AES-128-CBC(key `0123456789123456`, iv `2015030120123456`) of the JSON text.
 *
 * Neither body carries a token or a credential: they are `result` payloads of a search and of an
 * `info_new`, which hold catalogue data only.
 */
internal object PpcineesFixtures {

    /** Decrypted `search/result` answer: `code` 10000 and 3 items, third one `843444357`. */
    const val SEARCH_RESULT_ID = "843444357"
    const val SEARCH_RESULT_NAME = "Camino hacia el terror"
    const val SEARCH_RESULT_YEAR = "2003"
    const val SEARCH_RESULT_PIC = "https://79d0c.j5t2n.com/img/vod_pic/20231102/c17177919bf4.jpg"

    /** `POST /api/search/result` with `kw=Camino hacia el terror&pn=1`. */
    const val SEARCH_RESULT_BODY =
        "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" +
        "cqej3blLtkc0aA=="

    /** Decrypted `info_new` answer for `vod_id=843444357`: one collection entry. */
    const val INFO_NEW_URL = "http://79d0c.j5t2n.com/vod/1/2024/03/06/67287d7daf3d/index5.m3u8"

    /** `POST /api/vod/info_new` for `vod_id=843444357` (Camino hacia el terror, 2003). */
    const val INFO_NEW_BODY =
        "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"
}
