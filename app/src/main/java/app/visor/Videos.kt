package app.visor

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.ChipBinding
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.ClipActionsBinding
import app.visor.databinding.PickedRowBinding
import app.visor.databinding.RenameBinding
import app.visor.databinding.VideosBinding
import app.visor.databinding.ViewOptionsBinding
import java.io.IOException
import java.util.Date
import kotlin.concurrent.thread

/** The screen with all videos to watch without a website: whatever is on the phone, and so also what Oriel saved there. */
class Videos(private val view: VideosBinding, private val row: PickedRowBinding, private val activity: ComponentActivity, private val tell: (String) -> Unit) {
    companion object {
        /** Null for all folders. Stays while the app is open, like the screen itself. */
        private var folder: PhoneVideos.Place? = null
        /** Which videos are shown. */
        private var show = Library.Show.ALL
        /** A video and the folder it goes to, while Android asks about it. */
        private var moving: Pair<Uri, String>? = null
        /** A video and its new name, while Android asks about it. It stays when the screen is built anew, for example after the phone turns. */
        private var renaming: Pair<Uri, String>? = null
        /** What Android is being asked to move to the bin. Kept like [renaming]. */
        private var binned = emptySet<String>()
    }

    private val main = Handler(Looper.getMainLooper())
    private val items = Items()
    private val grid = GridLayoutManager(activity, 1)
    private var clips: List<Clip> = emptyList()
    private var shown: List<Clip> = emptyList()
    private var isLoaded = false
    private var isFailed = false
    private val picked = Picked { items.notifyItemRangeChanged(0, items.itemCount, Unit); lay() }
    /** What "All" picks: the videos on the screen. */
    private val pickable get() = shown.map { it.key }
    /** While videos are picked, their row takes the place of the bar at the bottom. */
    val isPicking get() = picked.isOn
    var onPicking: () -> Unit = {}
    private var wasPicking = false

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answerCame() }
    private val picker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::playFile) }
    private val bin = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val keys = binned
        binned = emptySet()
        if (result.resultCode != android.app.Activity.RESULT_OK) return@registerForActivityResult
        // A video in the bin is not one to go on watching.
        keys.forEach { Memory.forgetFilm(it); Pictures.forget(it) }
        PlayerActivity.gone(keys)
        picked.clear()
        tell("Deleted. Android keeps it in its bin for 30 days.")
        load()
    }

    private val edit = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        moving?.let { (uri, path) ->
            moving = null
            if (result.resultCode == android.app.Activity.RESULT_OK) PhoneVideos.move(uri, path) { isDone ->
                if (activity.isDestroyed) return@move
                tell(if (isDone) "Moved to ${path.trimEnd('/')}" else "Android could not move it. A file of that name may be there already.")
                load()
            }
            return@registerForActivityResult
        }
        val (uri, name) = renaming ?: return@registerForActivityResult
        renaming = null
        if (result.resultCode == android.app.Activity.RESULT_OK) PhoneVideos.rename(uri, name) { isDone ->
            if (activity.isDestroyed) return@rename
            if (!isDone) return@rename tell("Android could not rename it. Another file may have that name.")
            Memory.renameFilm(uri.toString(), PhoneVideos.title(name))
            PlayerActivity.renamed(uri.toString(), PhoneVideos.title(name))
            tell("Renamed")
            load()
        }
    }

    init {
        view.heading.text = activity.headline(activity.getString(R.string.your), activity.getString(R.string.videos_word))
        view.phone.layoutManager = grid
        onNewWidth(view.phone) { grid.spanCount = columns(view.phone) }
        view.phone.itemAnimator = null
        view.phone.adapter = items
        view.pickedClose.setOnClickListener { picked.clear() }
        // With everything picked, the same button lets all of it go again.
        view.pickedAll.setOnClickListener { if (view.pickedAll.isActivated) picked.clear() else picked.set(pickable) }
        row.share.setOnClickListener { share(clips.filter { it.key in picked }) }
        row.delete.setOnClickListener { moveToBin(clips.filter { it.key in picked }) }
        view.askYes.setOnClickListener { if (isFailed) load() else ask() }
        view.askFile.setOnClickListener { openFile() }
        view.sort.setOnClickListener { chooseOrder() }
        view.find.setOnClickListener { showSearch(!view.search.root.isVisible) }
        view.search.text.setHint(R.string.find_videos)
        view.search.text.doAfterTextChanged {
            view.search.empty.isVisible = !it.isNullOrEmpty()
            fill(fromTop = true)
        }
        view.search.empty.setOnClickListener { view.search.text.text.clear() }
    }

    fun start() {
        // Oriel's own videos are listed also before Android has been asked for the others.
        load()
        lay()
    }

    /** With nothing left out, so that what was just saved is in sight. */
    fun reveal() {
        show = Library.Show.ALL
        folder = null
        showSearch(false)
        fill(fromTop = true)
    }

    fun stop() = picked.clear()

    /** True when the search was open, so "back" only closes that. */
    fun goBack(): Boolean {
        if (picked.isOn) { picked.clear(); return true }
        return view.search.root.isVisible.also { if (it) showSearch(false) }
    }

    private fun lay() {
        val access = PhoneVideos.access(activity)
        val hasClips = clips.isNotEmpty()
        view.free.isVisible = hasClips
        view.free.text = when {
            shown.isEmpty() -> "No videos found"
            else -> "${videosWord(shown.size)} · ${readableSize(shown.sumOf { it.size })}"
        }
        val picking = picked.isOn
        view.pickedBar.isVisible = picking
        view.top.isVisible = !picking
        if (picking) {
            val all = pickable
            val isAll = all.isNotEmpty() && all.all { it in picked }
            view.pickedAll.isActivated = isAll
            view.pickedAll.contentDescription = activity.getString(if (isAll) R.string.unselect_all else R.string.select_all)
            view.pickedCount.text = if (isAll && picked.size > 1) "All ${picked.size} selected" else "${picked.size} selected"
            view.pickedSize.text = readableSize(clips.filter { it.key in picked }.sumOf { it.size })
            // Android has a bin for videos from version 11.
            row.delete.isVisible = Build.VERSION.SDK_INT >= 30
            // The button says what it is about to do, before it is tapped.
            row.deleteLabel.text = "Delete ${videosWord(picked.size)}"
            row.delete.contentDescription = row.deleteLabel.text
        }
        if (picking != wasPicking) {
            wasPicking = picking
            (if (picking) view.pickedBar else view.top).appear(-8f)
            // The keyboard of the search would cover the row with what can be done.
            if (picking) activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.root.windowToken, 0)
            onPicking()
        }
        view.find.isVisible = hasClips
        view.sort.isVisible = hasClips
        // Beside the buttons on a small phone, the name of the screen is smaller, so it stays on one line.
        view.heading.textSize = if (hasClips && activity.resources.configuration.isNarrow) 24f else 32f
        view.phone.isVisible = hasClips
        fillChips()
        view.foldersLine.isVisible = hasClips && view.folders.childCount > 1
        view.ask.isVisible = !hasClips && (access == PhoneVideos.Access.NONE || isLoaded)
        if (access == PhoneVideos.Access.NONE) {
            view.askTitle.text = "Watch your own videos here"
            view.askDetail.text = Privacy.asking()
        } else if (isFailed) {
            view.askTitle.text = "Could not load your videos"
            view.askDetail.text = "Your videos are still on your phone."
        } else {
            view.askTitle.text = "No videos yet"
            view.askDetail.text = if (access == PhoneVideos.Access.SOME) "You have not picked any videos for Oriel." else "Videos that you save, film or receive appear here."
        }
        val isRetry = isFailed && access != PhoneVideos.Access.NONE
        view.askYes.isVisible = isRetry || access != PhoneVideos.Access.ALL
        view.askYes.setText(if (isRetry) R.string.retry else if (access == PhoneVideos.Access.SOME) R.string.pick_more else R.string.show_mine)
    }

    // What Android lets Oriel see

    private fun ask() = permission.launch(PhoneVideos.permissions)

    /** Any one video, sound or list of them that lies on the phone, also without seeing the others. */
    private fun openFile() {
        runCatching { picker.launch(arrayOf("video/*", "audio/*", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/x-mpegURL", "application/dash+xml")) }
            .onFailure { tell("This phone has no app to pick a file with.") }
    }

    private fun answerCame() {
        load()
        if (PhoneVideos.access(activity) != PhoneVideos.Access.NONE || activity.shouldShowRequestPermissionRationale(PhoneVideos.permissions[0])) return
        // After two refusals, Android no longer asks. Then only its settings help.
        val sheet = Sheet(activity, "Android did not open your videos", "If you want them here, allow \"Photos and videos\" for Oriel in Android's settings. Opening a single file works without it.")
        sheet.show(listOf(
            Row("Android's settings", "Permissions, then Photos and videos", R.drawable.ic_settings, onClick = { sheet.close(); runCatching { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) } }),
            Row("Open a file", icon = R.drawable.ic_folder, onClick = { sheet.close(); openFile() }),
        ))
    }

    // The list

    private fun load() {
        PhoneVideos.load { list -> if (!activity.isDestroyed) show(list) }
    }

    fun show(list: List<Clip>?) {
        isFailed = list == null
        // What was listed before stays, when a later reading fails.
        if (list == null) { isLoaded = true; return lay() }
        clips = list
        isLoaded = true
        // A film that was watched before is listed under Home by the same name, also after it was renamed elsewhere.
        Memory.renameFilms(list.associate { it.key to it.title })
        if (list.none { PhoneVideos.placeOf(it.path) == folder }) folder = null
        picked.keepOnly(list.map { it.key }.toSet())
        fill()
        lay()
    }

    /** What is in the chips, to build them again only when that has changed, or the line would jump back under the finger. */
    private var chips = emptyList<Pair<String, Boolean>>()

    /** The line over the list: all of it, its folders, the favourites and the playlists. Each only where it has something. */
    private fun fillChips() {
        val folders = clips.map { PhoneVideos.placeOf(it.path) }.distinct().sorted()
        fun choose(which: Library.Show, of: PhoneVideos.Place? = null) {
            show = which
            folder = of
            fill(fromTop = true)
        }
        val next = buildList<Triple<String, Boolean, () -> Unit>> {
            add(Triple("All", show == Library.Show.ALL && folder == null) { choose(Library.Show.ALL) })
            if (folders.size > 1 || folder != null) folders.forEach { of -> add(Triple(PhoneVideos.titleOf(of), of == folder) { choose(show, if (of == folder) null else of) }) }
            if (show == Library.Show.UNFINISHED || show == Library.Show.WATCHED) add(Triple(show.title, true) { choose(Library.Show.ALL, folder) })
            if (show == Library.Show.FAVOURITES || clips.any { Memory.isFavourite(it.key) }) add(Triple(Library.Show.FAVOURITES.title, show == Library.Show.FAVOURITES) {
                choose(if (show == Library.Show.FAVOURITES) Library.Show.ALL else Library.Show.FAVOURITES, folder)
            })
            if (Memory.playlists.isNotEmpty()) add(Triple("Playlists", false, ::showPlaylists))
            // Only Oriel's own are listed until Android has been asked for the rest.
            if (clips.isNotEmpty() && PhoneVideos.access(activity) == PhoneVideos.Access.NONE) add(Triple(activity.getString(R.string.show_mine), false, ::ask))
        }
        val looks = next.map { it.first to it.second }
        if (looks != chips || view.folders.childCount != next.size) {
            chips = looks
            view.folders.removeAllViews()
            next.forEach { ChipBinding.inflate(activity.layoutInflater, view.folders, true) }
        }
        next.forEachIndexed { at, (name, isOn, tap) ->
            (view.folders.getChildAt(at) as android.widget.TextView).run {
                text = name
                isActivated = isOn
                isSelected = isOn
                setOnClickListener { tap() }
            }
        }
    }

    // Playlists

    /** The videos of [keys] that are here now, as the player takes them. */
    private fun itemsOf(keys: List<String>): List<PlayerActivity.Item> {
        val phone = clips.associateBy { it.key }
        return keys.mapNotNull { key -> phone[key]?.let(::item) }
    }

    private fun item(clip: Clip) = PlayerActivity.Item(clip.toVideo(), null).apply { file = clip.title; folder = clip.folder; isTall = clip.isTall }

    private fun showPlaylists() = Library.showPlaylists(activity, { keys -> itemsOf(keys).map { it.key to it.video.title } }, { keys, from ->
        val list = itemsOf(keys)
        list.firstOrNull { it.key == from }?.let { first -> PlayerActivity.open(activity, first.apply { list.forEach { it.list = list } }) }
    }, ::redraw)

    /** Favourites or playlists have changed. */
    private fun redraw() = fill()

    /** [fromTop] after a new order, folder or search: what is first now has to be seen. The list moves once it has been put in order. */
    private fun fill(fromTop: Boolean = false) {
        grid.spanCount = columns(view.phone)
        val typed = view.search.text.text.toString()
        shown = PhoneVideos.pick(clips, folder, typed, Memory.order).filter { Library.shows(show, it.key) }
        if (Memory.isReversed) shown = shown.asReversed()
        items.submitList(shown) { if (fromTop) view.phone.scrollToPosition(0) }
        // Positions and stills may be new, also when the list is the same.
        items.notifyItemRangeChanged(0, items.itemCount, Unit)
        // The number and size under the heading are about what is listed.
        lay()
    }

    private fun showSearch(on: Boolean) {
        if (view.search.root.isVisible == on) return
        view.search.root.isVisible = on
        if (on) view.search.root.appear(-8f)
        val keyboard = activity.getSystemService(InputMethodManager::class.java)
        if (on) { view.search.text.requestFocus(); view.search.text.post { keyboard.showSoftInput(view.search.text, 0) } }
        else { view.search.text.text.clear(); view.search.text.clearFocus(); keyboard.hideSoftInputFromWindow(view.root.windowToken, 0) }
    }

    /** Which videos are shown, how they lie, and in which order. */
    private fun chooseOrder() {
        val isPicked = PhoneVideos.access(activity) == PhoneVideos.Access.SOME
        val sheet = Sheet(activity, "Sort and view", if (isPicked) "Oriel sees only the videos you picked." else "")
        val options = ViewOptionsBinding.inflate(activity.layoutInflater)
        // Two lines of two, so that each name fits also with large text.
        val lines = listOf(options.shows, options.moreShows)
        val buttons = mutableListOf<Pair<Library.Show, View>>()
        Library.Show.entries.chunked(2).forEachIndexed { line, some ->
            some.forEach { which ->
                val button = ChoiceBinding.inflate(activity.layoutInflater, lines[line], true).root
                button.text = which.title
                button.squeezeToFit()
                buttons += which to button
            }
        }
        fun mark() = buttons.forEach { (which, button) -> button.isActivated = which == show; button.isSelected = which == show }
        buttons.forEach { (which, button) -> button.setOnClickListener { show = which; mark(); fill(fromTop = true) } }
        mark()
        showChoiceLine(options.views, listOf(false, true), Memory.isGrid, { if (it) "Grid" else "List" }) { isGrid ->
            if (Memory.isGrid != isGrid) { Memory.isGrid = isGrid; view.phone.recycledViewPool.clear(); view.phone.adapter = items; fill() }
        }
        sheet.addAbove(options.root)
        fun list() {
            val now = Memory.order
            val isReversed = Memory.isReversed
            fun choose(order: PhoneVideos.Order) {
                // A second tap on the order in use turns it round.
                val turned = order == now && !isReversed
                Memory.order = order
                Memory.isReversed = turned
                fill(fromTop = true)
                list()
            }
            sheet.show(PhoneVideos.Order.entries.map { order ->
                Row(order.title, if (order != now) "" else if (isReversed) "Turned round. Tap to put it back." else "Tap again to turn it round", isChosen = order == now, onClick = { choose(order) })
            } + Row("Open a file", icon = R.drawable.ic_folder, onClick = { sheet.close(); openFile() })
                + (if (isPicked) listOf(Row("Pick more videos", icon = R.drawable.ic_add, onClick = { sheet.close(); ask() })) else emptyList()))
        }
        list()
    }


    // One video

    /** The others in the list come after it, in the order of the screen. */
    private fun play(clip: Clip, from: View? = null) {
        val list = (if (clip in shown) shown else listOf(clip)).map(::item)
        PlayerActivity.open(activity, list.first { it.key == clip.key }.apply { list.forEach { it.list = list } }, from = from)
    }

    private fun playFile(uri: Uri) {
        // Without this, the film could not continue after the phone was restarted.
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        PlayerActivity.open(activity, itemFor(activity, uri) ?: return tell("This list holds no web addresses that Oriel can play."))
    }

    /** Null where the phone does not know when a video came, in place of the first day of 1970. */
    private fun addedOn(clip: Clip) = clip.added.takeIf { it > 0 }?.let { DateFormat.getMediumDateFormat(activity).format(Date(it)) }

    private fun more(clip: Clip) {
        val sheet = Sheet(activity, clip.title, listOfNotNull(clip.describe(), addedOn(clip)).filter { it.isNotEmpty() }.joinToString(" · ")).setPicture(PhoneVideos.still(clip.uri))
        val isFavourite = Memory.isFavourite(clip.key)
        val (favourite, playlist) = Library.rows(activity, clip.key, sheet, ::redraw)
        val actions = ClipActionsBinding.inflate(activity.layoutInflater)
        actions.favourite.setCompoundDrawablesWithIntrinsicBounds(0, if (isFavourite) R.drawable.ic_heart_on else R.drawable.ic_heart, 0, 0)
        actions.favourite.contentDescription = favourite.title
        actions.share.setOnClickListener { sheet.close(); share(listOf(clip)) }
        actions.favourite.setOnClickListener { favourite.onClick?.invoke() }
        actions.playlist.setOnClickListener { playlist.onClick?.invoke() }
        sheet.addAbove(actions.root).show(listOfNotNull(
            // As with the bin, Android can ask about a single file from version 11.
            if (Build.VERSION.SDK_INT >= 30) Row("Rename", icon = R.drawable.ic_text, onClick = { sheet.close(); rename(clip) }) else null,
            if (Build.VERSION.SDK_INT >= 30) Row("Move", icon = R.drawable.ic_folder, onClick = { sheet.close(); choosePlace(clip, isCopy = false) }) else null,
            Row("Copy to folder", "A second file, which takes ${readableSize(clip.size)}", R.drawable.ic_copy, onClick = { sheet.close(); choosePlace(clip, isCopy = true) }),
            Row("Save only the sound", "Puts it in your Music folder, for listening", R.drawable.ic_audio, onClick = { sheet.close(); saveSound(clip) }),
            Row("Details", icon = R.drawable.ic_film, onClick = { sheet.close(); details(clip) }),
            if (Build.VERSION.SDK_INT >= 30) Row("Delete", "Android asks once more, and keeps it in its bin for 30 days", R.drawable.ic_delete, onClick = { sheet.close(); moveToBin(listOf(clip)) }) else null,
        ))
    }

    /** The sound as it is in the video, in a file of its own. It goes on when the screen is left. */
    private fun saveSound(clip: Clip) {
        val task = Work.begin("sound ${clip.key}", clip.title, isCopy = true) ?: return tell("It is being saved already.")
        tell("Saving the sound…")
        thread {
            val said = try {
                Finish.sound(clip, { if (task.isCancelled) throw IOException() }) { bytes -> main.post { Work.moved(task, if (clip.size > 0) minOf(99, (bytes * 100 / clip.size).toInt()) else -1, bytes) } }
                "The sound is in your Music folder, under Oriel"
            } catch (problem: Exception) {
                if (task.isCancelled) Export.CANCELLED else (problem as? Finish.Failed)?.message ?: "The sound could not be saved."
            }
            main.post { Work.end(task); if (!activity.isDestroyed) tell(said) }
        }
    }

    private fun choosePlace(clip: Clip, isCopy: Boolean) {
        val sheet = Sheet(activity, if (isCopy) "Copy to" else "Move to", if (isCopy) "The video stays where it is, too." else "Android asks once before it moves the file.")
        fun take(path: String) {
            sheet.close()
            if (isCopy) {
                if (clip.size > Downloads.freeSpace) return tell("There is not enough free space for a copy.")
                tell("Copying… Keep Oriel open.")
                PhoneVideos.copy(clip, path) { isDone ->
                    if (activity.isDestroyed) return@copy
                    tell(if (isDone) "Copied to ${path.trimEnd('/')}" else "It could not be copied.")
                    load()
                }
            } else if (Build.VERSION.SDK_INT >= 30) {
                moving = clip.uri to path
                runCatching { edit.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(activity.contentResolver, listOf(clip.uri)).intentSender).build()) }
                    .onFailure { moving = null; tell("Android did not allow that.") }
            }
        }
        val places = PhoneVideos.places(clips).filter { isCopy || it != clip.path }
        sheet.show(places.map { path -> Row(path.trimEnd('/').substringAfterLast('/'), path.trimEnd('/'), R.drawable.ic_folder, onClick = { take(path) }) } +
            Row("New folder", "In Movies", R.drawable.ic_add, onClick = {
                val named = Sheet(activity, "New folder")
                val field = RenameBinding.inflate(activity.layoutInflater)
                field.name.hint = "Name of the folder"
                fun save() {
                    val path = PhoneVideos.newPlace(field.name.text.toString()) ?: return named.setNote("Type a name for the folder.")
                    named.close()
                    take(path)
                }
                field.save.setOnClickListener { save() }
                field.name.setOnEditorActionListener { _, _, _ -> save(); true }
                named.add(field.root).show(emptyList())
                field.name.requestFocus()
            }))
    }

    /** The file itself gets the new name, so that other apps show it too. */
    private fun rename(clip: Clip) {
        val file = PhoneVideos.fileName(clip.uri) ?: return tell("Android did not hand over the file's name.")
        val sheet = Sheet(activity, "Rename", "Android asks once before it changes the file.")
        val field = RenameBinding.inflate(activity.layoutInflater)
        field.name.setText(file.substringBeforeLast('.').ifEmpty { file })
        field.name.selectAll()
        fun save() {
            val name = PhoneVideos.renamed(field.name.text.toString(), file)
            sheet.close()
            if (name == null || Build.VERSION.SDK_INT < 30) return
            renaming = clip.uri to name
            runCatching { edit.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(activity.contentResolver, listOf(clip.uri)).intentSender).build()) }
                .onFailure { renaming = null; tell("Android did not allow that.") }
        }
        field.save.setOnClickListener { save() }
        field.name.setOnEditorActionListener { _, _, _ -> save(); true }
        sheet.add(field.root).show(emptyList())
        field.name.requestFocus()
        field.name.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(field.name, 0) }
    }

    private fun details(clip: Clip) = showDetails(activity,
        "Name" to clip.title,
        "Length" to clip.length.takeIf { it > 0 }?.let(::readableLength),
        "Size" to clip.size.takeIf { it > 0 }?.let(::readableSize),
        "Quality" to clip.height.takeIf { it > 0 }?.let { "${it}p" },
        "Format" to formatName(clip.type),
        "Added on" to addedOn(clip),
        "Folder" to clip.folder,
    )

    private fun share(chosen: List<Clip>) {
        val places = ArrayList(chosen.map { it.uri }.ifEmpty { return })
        val type = chosen.map { it.type }.distinct().singleOrNull()?.ifEmpty { null } ?: "video/*"
        val send = if (places.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, places[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, places)
        send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", places[0]).apply { places.drop(1).forEach { addItem(ClipData.Item(it)) } }
        activity.startActivity(Intent.createChooser(send, null))
    }

    /** Android asks once for all of them. */
    private fun moveToBin(chosen: List<Clip>) {
        if (Build.VERSION.SDK_INT < 30 || chosen.isEmpty()) return
        binned = chosen.map { it.key }.toSet()
        runCatching { bin.launch(IntentSenderRequest.Builder(MediaStore.createTrashRequest(activity.contentResolver, chosen.map { it.uri }, true).intentSender).build()) }
            .onFailure { tell("Android did not allow that.") }
    }

    private inner class Items : ListAdapter<Clip, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Clip>() {
        override fun areItemsTheSame(old: Clip, new: Clip) = old.uri == new.uri
        override fun areContentsTheSame(old: Clip, new: Clip) = old == new
    }) {
        override fun getItemViewType(position: Int) = if (Memory.isGrid) R.layout.video_tile else R.layout.clip

        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(LayoutInflater.from(parent.context).inflate(type, parent, false)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = VideoCard(holder.itemView).run {
            val clip = getItem(position)
            // A full line is one that was watched to its end.
            val watched = if (Memory.position(clip.key) == 0L && Memory.isDone(clip.key)) 100 else if (clip.length > 0) (Memory.position(clip.key) * 100 / clip.length).toInt() else 0
            frame.clipToOutline = true
            PhoneVideos.paint(clip.uri, picture)
            title.text = clip.title
            // A card of the grid is narrow, and the folder is named in the line above the videos.
            detail.text = if (Memory.isGrid) listOfNotNull(if (clip.height > 0) "${clip.height}p" else null, if (clip.size > 0) readableSize(clip.size) else null).joinToString(" · ")
                // In one folder, every line would end with the same name. "Other" holds several.
                else (if (folder == null || folder == PhoneVideos.Place.OTHER) clip else clip.copy(folder = "")).describe()
            detail.signs(activity.getColor(R.color.soft), isFavourite = Memory.isFavourite(clip.key))
            length?.text = android.text.format.DateUtils.formatElapsedTime(clip.length / 1000).removePrefix("0")
            length?.isVisible = clip.length > 0
            progress.progress = watched
            progress.isVisible = watched > 0
            val isNew = Memory.isNew(clip.key, clip.added)
            fresh.isVisible = isNew
            more.contentDescription = "More for ${clip.title}"
            more.setOnClickListener { more(clip) }
            more.showPick(root, picked.isOn, clip.key in picked)
            root.contentDescription = listOfNotNull("${if (picked.isOn) "" else "Play "}${clip.title}", "new".takeIf { isNew }, clip.length.takeIf { it > 0 }?.let(::readableLength), clip.describe(), "favourite".takeIf { Memory.isFavourite(clip.key) }).joinToString(", ")
            root.setOnClickListener { if (picked.isOn) picked.toggle(clip.key) else play(clip, frame) }
            root.setOnLongClickListener { picked.toggle(clip.key); true }
            Unit
        }
    }
}

/** What Oriel tells about what it can see. It differs, because Android did not always have a permission for videos alone. */
object Privacy {
    fun asking(version: Int = Build.VERSION.SDK_INT) = "From your camera, chats and downloads, with everything Oriel's player can do. Android will ask you first. " +
        (if (version >= 33) "Oriel then sees your videos only, no photos or other files. " else "This Android can only allow photos, music and videos together; Oriel opens the videos and nothing else. ") +
        "They never leave your phone, and websites cannot see them."

    fun closed(version: Int = Build.VERSION.SDK_INT) = "Contacts, messages, location, camera, microphone and other apps are closed to Oriel, and to every website in it. " +
        (if (version >= 33) "So are your photos and documents. A website gets a file only when you pick it yourself."
        else "A website gets a file only when you pick it yourself. If you show Oriel your videos, this Android also lets it read photos and music; Oriel does not open them.")
}

/** Another app, such as the phone's files, opens a video with Oriel. This hands it to the player and is gone. */
class OpenActivity : android.app.Activity() {
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        // Opened with Oriel, or shared to it.
        val isShared = intent?.action == Intent.ACTION_SEND
        @Suppress("DEPRECATION")
        val uri = if (isShared) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) else intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW }
        // Only what the other app may give away, never something from inside Oriel.
        if (uri?.scheme == "content" && !uri.authority.orEmpty().startsWith(packageName)) {
            // Android lets Oriel read it only this time, so there is nothing to continue later. Videos in the phone's own list are the exception.
            val isKnown = uri.authority == MediaStore.AUTHORITY && PhoneVideos.access(this) == PhoneVideos.Access.ALL
            val item = itemFor(this, uri, isPrivate = !isKnown)
            if (item != null && !isKnown && item.list.isEmpty()) item.remembersAs = keptNameFor(this, uri)
            if (item != null) PlayerActivity.open(this, item, uri)
            else android.widget.Toast.makeText(this, "This list holds no web addresses that Oriel can play.", android.widget.Toast.LENGTH_LONG).show()
        } else if (!isShared && (uri?.scheme == "http" || uri?.scheme == "https")) {
            PlayerActivity.open(this, itemForAddress(uri.toString(), intent.type.orEmpty(), intent.getStringExtra("title")))
        }
        finish()
    }
}

/**
 * How many videos stand side by side in [list]. It goes by the room that the list really has: the settings of the screen
 * can still say sideways for a moment after the player has been left.
 */
fun columns(list: View): Int {
    val width = list.width.takeIf { it > 0 }?.let { (it / list.resources.displayMetrics.density).toInt() } ?: list.resources.configuration.screenWidthDp
    return if (Memory.isGrid) (width / 170).coerceAtLeast(2) else (width / 360).coerceAtLeast(1)
}

/** Does [then] once [list] has another width than before, as when the phone is turned. */
fun onNewWidth(list: View, then: () -> Unit) = list.addOnLayoutChangeListener { _, left, _, right, _, wasLeft, _, wasRight, _ ->
    // Not in the middle of the layout that tells of it.
    if (right - left != wasRight - wasLeft) list.post(then)
}
