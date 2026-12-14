package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.Activities.TriggerActivity
import ca.pkay.rcloneexplorer.Database.DatabaseHandler
import ca.pkay.rcloneexplorer.Items.Task
import ca.pkay.rcloneexplorer.Items.Trigger
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.Services.TriggerService
import es.dmoral.toasty.Toasty
import java.util.ArrayList
import java.util.Calendar
import java.util.Date

class TriggerRecyclerViewAdapter(
    triggers: List<Trigger>,
    private val context: Context
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var triggers: MutableList<Trigger> = triggers.toMutableList()

    override fun getItemCount(): Int {
        return triggers.size
    }

    override fun getItemViewType(position: Int): Int {
        return triggers[position].type
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            VIEW_TYPE_INTERVAL -> {
                val intervalView = LayoutInflater.from(parent.context)
                    .inflate(R.layout.fragment_trigger_item_interval, parent, false)
                IntervalViewHolder(intervalView)
            }
            else -> {
                val scheduleView = LayoutInflater.from(parent.context)
                    .inflate(R.layout.fragment_trigger_item_schedule, parent, false)
                ScheduleViewHolder(scheduleView)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val selectedTrigger = triggers[position]

        val task: Task? = DatabaseHandler(context).getTask(selectedTrigger.triggerTarget)
        var targetTaskTitle = "ERR: NOTFOUND"
        if (task != null) {
            targetTaskTitle = task.title
        }

        when (holder.itemViewType) {
            VIEW_TYPE_SCHEDULE -> {
                val scheduleView = holder as ScheduleViewHolder
                scheduleView.mName.setText(selectedTrigger.title)
                scheduleView.mTarget.setText(targetTaskTitle)
                updateStatusIcon(selectedTrigger, scheduleView.mIcon)
                scheduleView.mIcon.setOnClickListener { setIconListener(selectedTrigger, scheduleView.mIcon) }
                scheduleView.mOptions.setOnClickListener { v -> showFileMenu(v, selectedTrigger) }

                scheduleView.setWeekdays(selectedTrigger)
                scheduleView.setTime(selectedTrigger, context)
            }

            VIEW_TYPE_INTERVAL -> {
                val intervalView = holder as IntervalViewHolder
                intervalView.mName.setText(selectedTrigger.title)
                intervalView.mTarget.setText(targetTaskTitle)
                updateStatusIcon(selectedTrigger, intervalView.mIcon)
                intervalView.mIcon.setOnClickListener { setIconListener(selectedTrigger, intervalView.mIcon) }
                intervalView.mOptions.setOnClickListener { v -> showFileMenu(v, selectedTrigger) }
                intervalView.setTime(selectedTrigger, context)
            }
        }
    }

    private fun updateStatusIcon(trigger: Trigger, button: ImageButton) {
        var d = ResourcesCompat.getDrawable(
            context.resources,
            R.drawable.ic_twotone_check_circle_24,
            null
        )
        if (!trigger.isEnabled) {
            d = ResourcesCompat.getDrawable(
                context.resources,
                R.drawable.ic_twotone_cancel_24,
                null
            )
        }
        button.setImageDrawable(d)
    }

    private fun setIconListener(trigger: Trigger, button: ImageButton) {
        val db = DatabaseHandler(context)
        trigger.isEnabled = !trigger.isEnabled
        db.updateTrigger(trigger)
        updateStatusIcon(trigger, button)

        var message = context.resources.getString(R.string.message_trigger_disabled)
        if (trigger.isEnabled) {
            message = context.resources.getString(R.string.message_trigger_enabled)
            TriggerService(context).queueTrigger()
        } else {
            TriggerService(context).cancelTrigger(trigger.id)
        }
        Toasty.info(context, message).show()
    }

    fun setList(data: ArrayList<Trigger>) {
        triggers = data
        notifyDataSetChanged()
    }

    private fun editTrigger(trigger: Trigger) {
        val intent = Intent(context, TriggerActivity::class.java)
        intent.putExtra(TriggerActivity.ID_EXTRA, trigger.id)
        context.startActivity(intent)
    }

    private fun copyTrigger(trigger: Trigger) {
        trigger.title = trigger.title + context.getString(R.string.trigger_copy_suffix)
        val newTrigger = DatabaseHandler(context).createTrigger(trigger, false)
        triggers.add(newTrigger)
        notifyItemInserted(triggers.size - 1)
    }

    fun deleteTrigger(trigger: Trigger) {
        TriggerService(context).cancelTrigger(trigger.id)
        DatabaseHandler(context).deleteTrigger(trigger.id)
        val index = triggers.indexOf(trigger)
        if (index >= 0) {
            triggers.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    private fun showFileMenu(view: View, trigger: Trigger) {
        val popupMenu = PopupMenu(context, view)
        popupMenu.menuInflater.inflate(R.menu.trigger_item_menu, popupMenu.menu)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_edit_trigger -> {
                    editTrigger(trigger)
                    true
                }
                R.id.action_copy_trigger -> {
                    copyTrigger(trigger)
                    true
                }
                R.id.action_delete_trigger -> {
                    deleteTrigger(trigger)
                    true
                }
                else -> false
            }
        }
        popupMenu.show()
    }

    class ScheduleViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        @JvmField
        val mView: View = itemView

        @JvmField
        val mIcon: ImageButton = itemView.findViewById(R.id.triggerIcon)

        @JvmField
        val mOptions: ImageButton = itemView.findViewById(R.id.triggerOptions)

        @JvmField
        val mName: TextView = itemView.findViewById(R.id.triggerName)

        @JvmField
        val mTime: TextView = itemView.findViewById(R.id.intervalLabel)

        @JvmField
        val mTarget: TextView = itemView.findViewById(R.id.trigger_target)

        @JvmField
        val mon: TextView = itemView.findViewById(R.id.trigger_enabled_mon)

        @JvmField
        val tue: TextView = itemView.findViewById(R.id.trigger_enabled_tue)

        @JvmField
        val wed: TextView = itemView.findViewById(R.id.trigger_enabled_wed)

        @JvmField
        val thu: TextView = itemView.findViewById(R.id.trigger_enabled_thu)

        @JvmField
        val fri: TextView = itemView.findViewById(R.id.trigger_enabled_fri)

        @JvmField
        val sat: TextView = itemView.findViewById(R.id.trigger_enabled_sat)

        @JvmField
        val sun: TextView = itemView.findViewById(R.id.trigger_enabled_sun)

        private fun setTextViewValue(view: TextView, disabled: Boolean) {
            if (!disabled) {
                view.setPaintFlags(view.getPaintFlags() or Paint.STRIKE_THRU_TEXT_FLAG)
            }
        }

        fun setWeekdays(trigger: Trigger) {
            setTextViewValue(mon, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_MON))
            setTextViewValue(tue, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_TUE))
            setTextViewValue(wed, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_WED))
            setTextViewValue(thu, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_THU))
            setTextViewValue(fri, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_FRI))
            setTextViewValue(sat, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_SAT))
            setTextViewValue(sun, trigger.isEnabledAtDay(Trigger.TRIGGER_DAY_SUN))
        }

        fun setTime(trigger: Trigger, context: Context) {
            val calendar = Calendar.getInstance()
            calendar.set(Calendar.HOUR_OF_DAY, trigger.time / 60)
            calendar.set(Calendar.MINUTE, trigger.time % 60)

            val dateFormat = android.text.format.DateFormat.getTimeFormat(context)
            mTime.setText(dateFormat.format(Date(calendar.timeInMillis)))
        }
    }

    class IntervalViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        @JvmField
        val mView: View = itemView

        @JvmField
        val mIcon: ImageButton = itemView.findViewById(R.id.triggerIcon)

        @JvmField
        val mName: TextView = itemView.findViewById(R.id.triggerName)

        @JvmField
        val mOptions: ImageButton = itemView.findViewById(R.id.triggerOptions)

        @JvmField
        val mIinterval: TextView = itemView.findViewById(R.id.intervalLabel)

        @JvmField
        val mTarget: TextView = itemView.findViewById(R.id.trigger_target)

        fun setTime(trigger: Trigger, context: Context) {
            val text = when (trigger.time) {
                15 -> context.getString(R.string.trigger_interval_15_min)
                30 -> context.getString(R.string.trigger_interval_30_min)
                120 -> context.getString(R.string.trigger_interval_120_min)
                else -> context.getString(R.string.trigger_interval_60_min)
            }
            mIinterval.setText(text)
        }
    }

    private companion object {
        const val VIEW_TYPE_SCHEDULE = 0
        const val VIEW_TYPE_INTERVAL = 1
    }
}
