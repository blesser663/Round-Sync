package ca.pkay.rcloneexplorer.Activities

import ca.pkay.rcloneexplorer.data.DataRepository
import ca.pkay.rcloneexplorer.appContainer
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Items.Filter
import ca.pkay.rcloneexplorer.Items.FilterEntry
import ca.pkay.rcloneexplorer.data.LocalDataRepository
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FilterEntryRecyclerViewAdapter
import ca.pkay.rcloneexplorer.util.ActivityHelper
import com.google.android.material.floatingactionbutton.FloatingActionButton
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import kotlinx.coroutines.launch

class FilterActivity : AppCompatActivity() {

    private lateinit var repository: DataRepository

    private lateinit var filterTitle: EditText
    private lateinit var filterList: RecyclerView
    private lateinit var saveButton: FloatingActionButton

    private var existingFilter: Filter? = null
    private var filters: ArrayList<FilterEntry> = arrayListOf()
    private var saving = false

    companion object {
        const val ID_EXTRA = "FILTER_EDIT_ID"
        const val SAVED_FILTER_ID_EXTRA = "filterId"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityHelper.applyTheme(this)
        setContentView(R.layout.activity_filter)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val actionBar = supportActionBar
        actionBar?.setDisplayHomeAsUpEnabled(true)

        filterTitle = findViewById(R.id.filter_title_textfield)
        filterList = findViewById(R.id.filter_filterlist)
        val newFilterEntry = findViewById<Button>(R.id.filter_add_filterentry_button)
        newFilterEntry.setOnClickListener {
            filters.add(FilterEntry(FilterEntry.FILTER_EXCLUDE, ""))
            filterList.adapter?.notifyItemInserted(filters.lastIndex)
        }

        repository = appContainer.dataRepository
        val filterId = intent.extras?.getLong(ID_EXTRA) ?: 0L
        saveButton = findViewById(R.id.saveButton)
        saveButton.isEnabled = false
        saveButton.setOnClickListener {
            if (existingFilter == null) {
                saveFilter()
            } else {
                persistFilterChanges()
            }
        }

        lifecycleScope.launch {
            if (filterId != 0L) {
                existingFilter = repository.getFilter(filterId)
                if (existingFilter == null) {
                    Toasty.error(
                        this@FilterActivity,
                        resources.getString(R.string.filteractivity_filter_not_found)
                    ).show()
                    finish()
                    return@launch
                }
                filters = existingFilter!!.getFilters()
            }
            filterTitle.setText(existingFilter?.title)
            prepareFilterList()
            saveButton.isEnabled = true
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun persistFilterChanges() {
        val updatedFilter = getFilterValues(existingFilter!!.id) ?: return
        save()
        lifecycleScope.launch {
            repository.updateFilter(updatedFilter)
            finishWithResult(updatedFilter)
        }
    }

    private fun saveFilter() {
        val newFilter = getFilterValues(0) ?: return
        save()
        lifecycleScope.launch {
            val filter = repository.createFilter(newFilter)
            finishWithResult(filter)
        }
    }

    private fun save() {
        saving = true
        saveButton.isEnabled = false
    }

    private fun finishWithResult(filter: Filter) {
        if (saving) {
            val resultIntent = Intent()
            resultIntent.putExtra(SAVED_FILTER_ID_EXTRA, filter.id)
            setResult(Activity.RESULT_OK, resultIntent)
            finish()
        }
    }

    private fun getFilterValues(id: Long): Filter? {
        val filterToPopulate = Filter(id)
        filterToPopulate.title = filterTitle.text.toString()
        filterToPopulate.setFilters(filters)
        if (filterTitle.text.toString() == "") {
            Toasty.error(
                this.applicationContext,
                getString(R.string.filter_data_validation_error_no_title),
                Toast.LENGTH_SHORT,
                true
            ).show()
            return null
        }
        return filterToPopulate
    }

    private fun prepareFilterList() {
        val adapter = FilterEntryRecyclerViewAdapter(filters)
        filterList.layoutManager = LinearLayoutManager(this)
        filterList.itemAnimator = LandingAnimator()
        filterList.adapter = adapter
    }
}
