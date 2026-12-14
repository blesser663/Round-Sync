package ca.pkay.rcloneexplorer.Activities

internal data class LibraryCredit(
    val name: String,
    val url: String,
    val licence: String,
    val licenceUrl: String
)

internal val libraryCredits = listOf(
    LibraryCredit(
        "Android Support Libraries",
        "https://developer.android.com/topic/libraries/support-library/",
        "Licensed under Apache-2.0",
        "http://www.apache.org/licenses/LICENSE-2.0"
    ),
    LibraryCredit(
        "Floating Action Button Speed Dial",
        "https://github.com/leinardi/FloatingActionButtonSpeedDial",
        "Licensed under Apache-2.0",
        "https://github.com/leinardi/FloatingActionButtonSpeedDial/blob/master/LICENSE"
    ),
    LibraryCredit(
        "Glide",
        "https://github.com/bumptech/glide",
        "BSD, part MIT and Apache 2.0",
        "https://github.com/bumptech/glide/blob/master/LICENSE"
    ),
    LibraryCredit(
        "MarkDown View",
        "https://github.com/falnatsheh/MarkdownView",
        "Licensed under Apache-2.0",
        "https://github.com/falnatsheh/MarkdownView/blob/master/license.txt"
    ),
    LibraryCredit(
        "Material Design",
        "https://github.com/Templarian/MaterialDesign",
        "Licensed under SIL Open Font 1.1",
        "http://scripts.sil.org/cms/scripts/page.php?item_id=OFL_web"
    ),
    LibraryCredit(
        "Rclone",
        "https://github.com/ncw/rclone",
        "Licensed under MIT",
        "https://github.com/ncw/rclone/blob/master/COPYING"
    ),
    LibraryCredit(
        "Recyclerview Animators",
        "https://github.com/wasabeef/recyclerview-animators",
        "Licensed under Apache 2.0",
        "https://github.com/wasabeef/recyclerview-animators/blob/master/LICENSE"
    ),
    LibraryCredit(
        "Toasty",
        "https://github.com/GrenderG/Toasty",
        "Licensed under LGPL-3.0",
        "https://github.com/GrenderG/Toasty/blob/master/LICENSE"
    ),
    LibraryCredit(
        "rcloneExplorer",
        "https://github.com/kaczmarkiewiczp/rcloneExplorer",
        "Licensed under MIT",
        "https://github.com/kaczmarkiewiczp/rcloneExplorer/blob/e5afbfda50c747bc088543dab9576d80bf99ec63/LICENSE"
    ),
    LibraryCredit(
        "OkHttp",
        "https://square.github.io/okhttp",
        "Licensed under Apache 2.0",
        "https://square.github.io/okhttp/#license"
    ),
    LibraryCredit(
        "RFC 3339 Date Parser",
        "https://github.com/x0b/rfc3339parser",
        "Licensed under MIT",
        "https://github.com/x0b/rfc3339parser/blob/master/LICENSE"
    ),
    LibraryCredit(
        "unDraw - Open Source Illustrations",
        "https://undraw.co/",
        "Licensed under Custom License",
        "https://undraw.co/license"
    ),
)
