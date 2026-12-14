package ca.pkay.rcloneexplorer.Activities

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.FilterViewModel
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RecyclerViewAdapters.FilterEntryRecyclerViewAdapter
import ca.pkay.rcloneexplorer.appContainer
import ca.pkay.rcloneexplorer.util.ActivityHelper
import com.google.android.material.floatingactionbutton.FloatingActionButton
import es.dmoral.toasty.Toasty
import jp.wasabeef.recyclerview.animators.LandingAnimator
import kotlinx.coroutines.launch

class FilterActivity : AppCompatActivity() {

    private lateinit var filterTitle: EditText
    private lateinit var filterList: RecyclerView
    private lateinit var saveButton: FloatingActionButton
    private lateinit var adapter: FilterEntryRecyclerViewAdapter
    private lateinit var viewModel: FilterViewModel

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
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        filterTitle = findViewById(R.id.filter_title_textfield)
        filterList = findViewById(R.id.filter_filterlist)
        val newFilterEntry = findViewById<Button>(R.id.filter_add_filterentry_button)
        newFilterEntry.setOnClickListener { viewModel.addEntry() }

        val filterId = intent.extras?.getLong(ID_EXTRA) ?: 0L
        viewModel = ViewModelProvider(
            this,
            FilterViewModel.factory(appContainer.dataRepository, filterId)
        )[FilterViewModel::class.java]

        saveButton = findViewById(R.id.saveButton)
        saveButton.isEnabled = false
        saveButton.setOnClickListener { viewModel.save() }

        adapter = FilterEntryRecyclerViewAdapter(
            entries = emptyList(),
            onEntryChanged = viewModel::updateEntry,
            onRemove = viewModel::removeEntry
        )
        filterList.layoutManager = LinearLayoutManager(this)
        filterList.itemAnimator = LandingAnimator()
        filterList.adapter = adapter

        filterTitle.doAfterTextChanged { viewModel.setTitle(it?.toString().orEmpty()) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect(::render) }
                launch { viewModel.effects.collect(::handleEffect) }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun render(state: FilterViewModel.UiState) {
        if (filterTitle.text.toString() != state.title) {
            filterTitle.setText(state.title)
            filterTitle.setSelection(state.title.length)
        }
        adapter.setEntries(state.entries)
        saveButton.isEnabled = !state.loading && !state.saving
    }

    private fun handleEffect(effect: FilterViewModel.Effect) {
        when (effect) {
            FilterViewModel.Effect.NotFound -> {
                Toasty.error(
                    this,
                    resources.getString(R.string.filteractivity_filter_not_found)
                ).show()
                finish()
            }
            FilterViewModel.Effect.ValidationError -> {
                Toasty.error(
                    applicationContext,
                    getString(R.string.filter_data_validation_error_no_title),
                    Toast.LENGTH_SHORT,
                    true
                ).show()
            }
            is FilterViewModel.Effect.Saved -> {
                val resultIntent = Intent()
                resultIntent.putExtra(SAVED_FILTER_ID_EXTRA, effect.filterId)
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            }
        }
    }
}
