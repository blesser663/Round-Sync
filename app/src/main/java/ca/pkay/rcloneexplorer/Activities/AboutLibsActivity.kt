package ca.pkay.rcloneexplorer.Activities

import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.AboutLibrariesAdapter

class AboutLibsActivity : AboutScreen(R.layout.activity_about_libs) {
    override fun bindContent() {
        findViewById<RecyclerView>(R.id.about_libs_list).apply {
            setHasFixedSize(true)
            layoutManager = LinearLayoutManager(context)
            adapter = AboutLibrariesAdapter(libraryCredits, ::openLink)
        }
    }
}
