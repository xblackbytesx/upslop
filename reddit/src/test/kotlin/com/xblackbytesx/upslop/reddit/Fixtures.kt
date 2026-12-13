// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

/** Hand-written JSON in Reddit's shapes (raw_json=1), trimmed to the fields UpSlop reads. */
object Fixtures {
    fun post(
        id: String,
        sub: String = "pics",
        score: Int = 10,
        created: Long = 1_765_000_000,
        extra: String = "",
        title: String = "Post $id",
    ) = """{"kind":"t3","data":{"id":"$id","name":"t3_$id","subreddit":"$sub","author":"alice","title":"$title",
        "selftext":"","score":$score,"upvote_ratio":0.97,"num_comments":12,"created_utc":$created.0,
        "permalink":"/r/$sub/comments/$id/x/","url":"https://www.reddit.com/r/$sub/comments/$id/x/","domain":"self.$sub",
        "is_self":true,"over_18":false,"spoiler":false,"stickied":false,"locked":false,"archived":false,
        "likes":null,"saved":false,"link_flair_text":null,
        "sr_detail":{"community_icon":"https://styles.redditmedia.com/icon.png?width=256&s=abc","icon_img":""}$extra}}"""

    fun listing(after: String?, vararg posts: String) =
        """{"kind":"Listing","data":{"after":${after?.let { "\"$it\"" } ?: "null"},"children":[${posts.joinToString(",")}]}}"""

    const val IMAGE_EXTRA = ""","is_self":false,"post_hint":"image","url":"https://i.redd.it/abc.jpg","domain":"i.redd.it",
        "preview":{"images":[{"source":{"url":"https://preview.redd.it/abc.jpg?s=1","width":3000,"height":2000},
        "resolutions":[{"url":"https://preview.redd.it/abc.jpg?width=640","width":640,"height":426},
                       {"url":"https://preview.redd.it/abc.jpg?width=108","width":108,"height":72},
                       {"url":"https://preview.redd.it/abc.jpg?width=1080","width":1080,"height":720}],"variants":{}}]}"""

    const val VIDEO_EXTRA = ""","is_self":false,"is_video":true,"url":"https://v.redd.it/vid1","domain":"v.redd.it",
        "secure_media":{"reddit_video":{"hls_url":"https://v.redd.it/vid1/HLSPlaylist.m3u8","dash_url":"https://v.redd.it/vid1/DASHPlaylist.mpd",
        "fallback_url":"https://v.redd.it/vid1/CMAF_720.mp4","width":1280,"height":720,"duration":31,"is_gif":false,"has_audio":true}},
        "preview":{"images":[{"source":{"url":"https://external-preview.redd.it/poster.png","width":1280,"height":720},"resolutions":[]}]}"""

    const val GIF_EXTRA = ""","is_self":false,"post_hint":"image","url":"https://i.redd.it/fun.gif","domain":"i.redd.it",
        "preview":{"images":[{"source":{"url":"https://preview.redd.it/fun.gif?s=1","width":480,"height":270},"resolutions":[],
        "variants":{"mp4":{"source":{"url":"https://preview.redd.it/fun.gif?format=mp4","width":480,"height":270},"resolutions":[]}}}]}"""

    const val GALLERY_EXTRA = ""","is_self":false,"is_gallery":true,"url":"https://www.reddit.com/gallery/g1","domain":"reddit.com",
        "gallery_data":{"items":[{"media_id":"m2","id":1,"caption":"second first"},{"media_id":"m1","id":2},{"media_id":"bad","id":3}]},
        "media_metadata":{
          "m1":{"status":"valid","e":"Image","m":"image/jpg","s":{"u":"https://preview.redd.it/m1.jpg","x":1000,"y":1000},"p":[{"u":"https://preview.redd.it/m1.jpg?width=320","x":320,"y":320}]},
          "m2":{"status":"valid","e":"AnimatedImage","m":"image/gif","s":{"gif":"https://i.redd.it/m2.gif","mp4":"https://preview.redd.it/m2.gif?format=mp4","x":400,"y":300},"p":[]},
          "bad":{"status":"failed"}}"""

    const val LINK_EXTRA = ""","is_self":false,"url":"https://example.com/article","domain":"example.com","post_hint":"link",
        "preview":{"images":[{"source":{"url":"https://external-preview.redd.it/link.jpg","width":1200,"height":630},"resolutions":[]}]}"""

    const val IMGUR_GIFV_EXTRA = ""","is_self":false,"url":"https://i.imgur.com/AbCd.gifv","domain":"i.imgur.com""""

    const val COMMENTS = """[
      {"kind":"Listing","data":{"after":null,"children":[${'$'}POST]}},
      {"kind":"Listing","data":{"after":null,"children":[
        {"kind":"t1","data":{"id":"c1","name":"t1_c1","parent_id":"t3_p1","author":"alice","body":"top **level**","score":50,"likes":true,
          "saved":false,"created_utc":1765000100.0,"depth":0,"is_submitter":true,"stickied":false,"distinguished":null,"edited":1765000200.0,
          "replies":{"kind":"Listing","data":{"children":[
            {"kind":"t1","data":{"id":"c2","name":"t1_c2","parent_id":"t1_c1","author":"bob","body":"reply","score":3,"likes":null,
              "created_utc":1765000300.0,"depth":1,"edited":false,"replies":""}},
            {"kind":"more","data":{"id":"m1","name":"t1_m1","parent_id":"t1_c1","depth":1,"count":4,"children":["c5","c6","c7","c8"]}}
          ]}}}},
        {"kind":"t1","data":{"id":"c3","name":"t1_c3","parent_id":"t3_p1","author":"carol","body":"second","score":-2,"likes":false,
          "created_utc":1765000400.0,"depth":0,"edited":false,"score_hidden":true,"replies":""}}
      ]}}]"""

    const val MORE_CHILDREN = """{"json":{"errors":[],"data":{"things":[
      {"kind":"t1","data":{"id":"c5","name":"t1_c5","parent_id":"t1_c1","author":"dan","body":"five","score":1,"created_utc":1.0,"replies":""}},
      {"kind":"t1","data":{"id":"c9","name":"t1_c9","parent_id":"t1_c5","author":"eve","body":"under five","score":1,"created_utc":2.0,"replies":""}},
      {"kind":"t1","data":{"id":"c6","name":"t1_c6","parent_id":"t1_c1","author":"fay","body":"six","score":1,"created_utc":3.0,"replies":""}},
      {"kind":"more","data":{"id":"m9","name":"t1_m9","parent_id":"t1_c6","count":2,"children":["c10","c11"]}}
    ]}}}"""
}
