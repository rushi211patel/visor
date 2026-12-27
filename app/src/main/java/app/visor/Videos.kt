package app.visor

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.media3.exoplayer.offline.Download
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.visor.databinding.ChipBinding
import app.visor.databinding.ChoiceBinding
import app.visor.databinding.PickedRowBinding
import app.visor.databinding.RenameBinding
import app.visor.databinding.StepBinding
import app.visor.databinding.VideosBinding
import app.visor.databinding.ViewOptionsBinding
import java.util.Date

/** The screen with all videos to watch without a website: the ones saved in Oriel, and the ones that are on the phone anyway. */
class Videos(private val view: VideosBinding, private val row: PickedRowBinding, private val activity: ComponentActivity, private val saved: Saved, private val tell: (String) -> Unit) {
    companion object {
        /** Which of the two lists is shown. Stays while the app is open, like the screen itself. */
        var isPhone = false
        /** Null for all folders. */
        private var folder: String? = null
        /** Which videos of either list are shown. */
        private var show = Library.Show.ALL
        /** A video and the folder it goes to, while Android asks about it. */
        private var moving: Pair<Uri, String>? = null
        /** A video and its new name, while Android asks about it. It stays when the screen is built anew, for example after the phone turns. */
        private var renaming: Pair<Uri, String>? = null
        /** What Android is being asked to move to the bin. Kept like [renaming]. */
        private var binned = emptySet<String>()
    }

    private val items = Items()
    private val grid = GridLayoutManager(activity, 1)
    /** To the start screen, where a video is looked for. */
    var findVideo: () -> Unit = {}
    private var clips: List<Clip> = emptyList()
    private var shown: List<Clip> = emptyList()
    private var isLoaded = false
    private var isFailed = false
    private var isStarted = false
    /** Videos of the phone that are picked. The saved list keeps its own. */
    private val clipsPicked = Picked { items.notifyItemRangeChanged(0, items.itemCount, Unit); lay() }
    private val picked get() = if (isPhone) clipsPicked else saved.picked
    /** What "All" picks: the films of the list that is on the screen. */
    private val pickable get() = if (isPhone) shown.map { it.key } else saved.shown.map { it.request.id }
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
        clipsPicked.clear()
        tell("Moved to the phone's bin. Android empties it after 30 days.")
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
        saved.onEmpty = ::lay
        saved.onPicked = ::lay
        saved.onListed = ::lay
        saved.onLock = ::lay
        view.pickedClose.setOnClickListener { picked.clear() }
        // With everything picked, the same button lets all of it go again.
        view.pickedAll.setOnClickListener { if (view.pickedAll.isActivated) picked.clear() else picked.set(pickable) }
        row.share.setOnClickListener { share(clips.filter { it.key in clipsPicked }) }
        row.delete.setOnClickListener { if (isPhone) moveToBin(clips.filter { it.key in clipsPicked }) else saved.deletePicked() }
        view.savedEmpty.run {
            listOf(R.string.step_open, R.string.step_start, R.string.step_save).forEachIndexed { index, words ->
                StepBinding.inflate(activity.layoutInflater, steps, true).run { number.text = "${index + 1}"; this.words.setText(words) }
            }
            findVideo.setOnClickListener { this@Videos.findVideo() }
            watchPhone.setOnClickListener { switchTo(true) }
        }
        view.partSaved.setOnClickListener { switchTo(false) }
        view.partPhone.setOnClickListener { switchTo(true) }
        view.askYes.setOnClickListener { if (isFailed) load() else ask() }
        view.askFile.setOnClickListener { openFile() }
        view.sort.setOnClickListener { chooseOrder() }
        view.find.setOnClickListener { showSearch(!view.search.root.isVisible) }
        view.search.text.setHint(R.string.find_videos)
        view.search.text.doAfterTextChanged {
            view.search.empty.isVisible = !it.isNullOrEmpty()
            saved.query = if (isPhone) "" else it.toString()
            fill(fromTop = true)
            lay()
        }
        view.search.empty.setOnClickListener { view.search.text.text.clear() }
    }

    fun start() { isStarted = true; saved.show = show; switchTo(isPhone) }
    /** The saved list with nothing left out, so that what was just saved is in sight. */
    fun reveal() {
        show = Library.Show.ALL
        saved.show = show
        folder = null
        showSearch(false)
        if (isStarted) { switchTo(false); fill(fromTop = true) } else isPhone = false
    }

    fun stop() {
        isStarted = false; clipsPicked.clear(); saved.picked.clear(); saved.stop()
        // Oriel was left and has locked: nothing private may still be drawn when it comes back.
        if (PrivateLock.isLocked) saved.relist()
    }

    /** True when the search was open, so "back" only closes that. */
    fun goBack(): Boolean {
        if (picked.isOn) { picked.clear(); return true }
        return view.search.root.isVisible.also { if (it) showSearch(false) }
    }

    private fun switchTo(phone: Boolean) {
        // Each list is searched for itself.
        val isOther = phone != isPhone
        if (isOther) { clipsPicked.clear(); saved.picked.clear(); showSearch(false) }
        isPhone = phone
        // The videos of the phone are read for either list, as their number stands on the button.
        if (phone) saved.stop() else saved.start()
        if (phone || PhoneVideos.access(activity) != PhoneVideos.Access.NONE) load()
        lay()
        if (isOther) listOf(view.saved, view.savedEmpty.root, view.phone, view.ask).filter { it.isVisible }.forEach { it.appear() }
    }

    private fun lay() {
        val access = PhoneVideos.access(activity)
        val hasClips = isPhone && access != PhoneVideos.Access.NONE && clips.isNotEmpty()
        view.partSaved.isActivated = !isPhone
        view.partPhone.isActivated = isPhone
        view.partSaved.isSelected = !isPhone
        view.partPhone.isSelected = isPhone
        val saving = if (isPhone) Downloads.all().filter { it.state == Download.STATE_COMPLETED && !(PrivateLock.isLocked && Downloads.video(it.request).isPrivate) } else saved.films
        fun part(name: Int, count: Int) = activity.getString(name) + if (count > 0) " · $count" else ""
        view.partSaved.text = part(R.string.saved, saving.size)
        view.partPhone.text = part(R.string.on_phone, if (access != PhoneVideos.Access.NONE && isLoaded) clips.size else 0)
        view.free.isVisible = !isPhone || hasClips
        fun found(count: Int, size: Long) = "${videosWord(count)} · ${readableSize(size)}"
        view.free.text = when {
            // The whole list is counted on its tab already.
            isPhone -> if (shown.isEmpty()) "No videos found" else if (shown.size == clips.size) readableSize(shown.sumOf { it.size }) else found(shown.size, shown.sumOf { it.size })
            saved.isNothingFound -> "No videos found"
            saved.query.isNotBlank() && saved.shown.isNotEmpty() -> found(saved.shown.size, saved.shown.sumOf { it.bytesDownloaded })
            else -> listOfNotNull(saved.bytes.takeIf { it > 0 }?.let { "${readableSize(it)} used" }, readableSize(Downloads.freeSpace).replace(Regex("""\.\d"""), "") + " free").joinToString(" · ")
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
            view.pickedSize.text = readableSize(if (isPhone) clips.filter { it.key in clipsPicked }.sumOf { it.size } else saved.films.filter { it.request.id in saved.picked }.sumOf { it.bytesDownloaded })
            row.share.isVisible = isPhone
            // Android has a bin for videos from version 11.
            row.delete.isVisible = !isPhone || Build.VERSION.SDK_INT >= 30
            // The button says what it is about to do, before it is tapped.
            row.deleteLabel.text = if (isPhone) "Move ${videosWord(picked.size)} to the bin" else "Delete ${videosWord(picked.size)}"
            row.delete.contentDescription = row.deleteLabel.text
        }
        if (picking != wasPicking) {
            wasPicking = picking
            (if (picking) view.pickedBar else view.top).appear(-8f)
            // The keyboard of the search would cover the row with what can be done.
            if (picking) activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.root.windowToken, 0)
            onPicking()
        }
        // Both lists can be searched and put in order, once there is something in them.
        val isListed = if (isPhone) hasClips else saved.films.isNotEmpty()
        view.find.isVisible = isListed
        view.sort.isVisible = isListed
        // Beside the buttons on a small phone, the name of the screen is smaller, so it stays on one line.
        view.heading.textSize = if (isListed && activity.resources.configuration.isNarrow) 22f else 32f
        view.saved.isVisible = !isPhone
        view.savedEmpty.root.isVisible = !isPhone && saved.isEmpty
        // On a short screen the next step matters more than the drawing.
        view.savedEmpty.art.isVisible = !activity.resources.configuration.isShort
        view.phone.isVisible = hasClips
        fillChips()
        view.foldersLine.isVisible = isListed && view.folders.childCount > 1
        view.ask.isVisible = isPhone && !hasClips && (access == PhoneVideos.Access.NONE || isLoaded)
        if (access == PhoneVideos.Access.NONE) {
            view.askTitle.text = "Watch your own videos here"
            view.askDetail.text = Privacy.asking()
        } else if (isFailed) {
            view.askTitle.text = "Could not load your videos"
            view.askDetail.text = "Your videos are still on your phone."
        } else {
            view.askTitle.text = "No videos yet"
            view.askDetail.text = if (access == PhoneVideos.Access.SOME) "You have not picked any videos for Oriel." else "Videos from your camera, chats and downloads appear here."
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
        if (PhoneVideos.access(activity) == PhoneVideos.Access.NONE) { clips = emptyList(); isLoaded = false; return lay() }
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
        if (list.none { it.folder == folder }) folder = null
        clipsPicked.keepOnly(list.map { it.key }.toSet())
        fill()
        lay()
    }

    /** What is in the chips, to build them again only when that has changed, or the line would jump back under the finger. */
    private var chips = emptyList<Pair<String, Boolean>>()

    /** The line over a list: all of it, the favourites, the playlists, and on the phone's list its folders. Each only where it has something. */
    private fun fillChips() {
        val keys = if (isPhone) clips.map { it.key } else saved.films.map { it.request.id }
        val folders = if (isPhone) PhoneVideos.folders(clips) else emptyList()
        val isAll = show == Library.Show.ALL && (!isPhone || folder == null)
        fun choose(which: Library.Show, of: String? = null) {
            show = which
            saved.show = which
            folder = of
            fill(fromTop = true)
            lay()
        }
        val next = buildList<Triple<String, Boolean, () -> Unit>> {
            add(Triple("All", isAll) { choose(Library.Show.ALL) })
            if (show == Library.Show.UNFINISHED || show == Library.Show.WATCHED) add(Triple(show.title, true) { choose(Library.Show.ALL, folder) })
            if (show == Library.Show.FAVOURITES || keys.any(Memory::isFavourite)) add(Triple(Library.Show.FAVOURITES.title, show == Library.Show.FAVOURITES) {
                choose(if (show == Library.Show.FAVOURITES) Library.Show.ALL else Library.Show.FAVOURITES, folder)
            })
            if (Memory.playlists.isNotEmpty()) add(Triple("Playlists", false, ::showPlaylists))
            if (folders.size > 1 || isPhone && folder != null) folders.forEach { name -> add(Triple(name, name == folder) { choose(show, if (name == folder) null else name) }) }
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

    /** The videos of [keys] that are here now, saved or on the phone, as the player takes them. */
    private fun itemsOf(keys: List<String>): List<PlayerActivity.Item> {
        val ready = Downloads.all().filter { it.state == Download.STATE_COMPLETED && !(PrivateLock.isLocked && Downloads.video(it.request).isPrivate) }.associateBy { it.request.id }
        val phone = clips.associateBy { it.key }
        return keys.mapNotNull { key ->
            ready[key]?.let { PlayerActivity.Item(Downloads.video(it.request), it.request) }
                ?: phone[key]?.let { clip -> PlayerActivity.Item(clip.toVideo(), null).apply { file = clip.title; folder = clip.folder; isTall = clip.isTall } }
        }
    }

    private fun showPlaylists() = Library.showPlaylists(activity, { keys -> itemsOf(keys).map { it.key to it.video.title } }, { keys, from ->
        val list = itemsOf(keys)
        list.firstOrNull { it.key == from }?.let { first -> PlayerActivity.open(activity, first.apply { list.forEach { it.list = list } }) }
    }, ::redraw)

    /** Favourites or playlists have changed. */
    private fun redraw() {
        saved.relist()
        fill()
        lay()
    }

    /** [fromTop] after a new order, folder or search: what is first now has to be seen. The list moves once it has been put in order. */
    private fun fill(fromTop: Boolean = false) {
        grid.spanCount = columns(view.phone)
        val typed = view.search.text.text.toString()
        shown = PhoneVideos.pick(clips, folder, if (isPhone) typed else "", Memory.order).filter { Library.shows(show, it.key) }
        if (Memory.isReversed) shown = shown.asReversed()
        items.submitList(shown) { if (fromTop) view.phone.scrollToPosition(0) }
        // Positions and stills may be new, also when the list is the same.
        items.notifyItemRangeChanged(0, items.itemCount, Unit)
        // The number and size under the heading are about what is listed.
        if (isPhone) lay()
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
        val isPicked = isPhone && PhoneVideos.access(activity) == PhoneVideos.Access.SOME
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
        buttons.forEach { (which, button) -> button.setOnClickListener { show = which; saved.show = which; mark(); fill(fromTop = true); lay() } }
        mark()
        showChoiceLine(options.views, listOf(false, true), Memory.isGrid, { if (it) "Grid" else "List" }) { isGrid ->
            if (Memory.isGrid != isGrid) { Memory.isGrid = isGrid; view.phone.recycledViewPool.clear(); view.phone.adapter = items; saved.layAgain(); fill() }
        }
        sheet.addAbove(options.root)
        fun list() {
            val now = if (isPhone) Memory.order else Memory.savedOrder
            val isReversed = if (isPhone) Memory.isReversed else Memory.isSavedReversed
            fun choose(order: PhoneVideos.Order) {
                // A second tap on the order in use turns it round.
                val turned = order == now && !isReversed
                if (isPhone) { Memory.order = order; Memory.isReversed = turned; fill(fromTop = true) } else { Memory.savedOrder = order; Memory.isSavedReversed = turned; saved.sortAgain() }
                list()
            }
            sheet.show(PhoneVideos.Order.entries.map { order ->
                Row(order.title, if (order != now) "" else if (isReversed) "Turned round. Tap to put it back." else "Tap again to turn it round", isChosen = order == now, onClick = { choose(order) })
            } + (if (isPhone) listOf(Row("Open a file", icon = R.drawable.ic_folder, onClick = { sheet.close(); openFile() })) else emptyList())
                + (if (isPicked) listOf(Row("Pick more videos", icon = R.drawable.ic_add, onClick = { sheet.close(); ask() })) else emptyList()))
        }
        list()
    }


    // One video

    /** The others in the list come after it, in the order of the screen. */
    private fun play(clip: Clip, from: View? = null) {
        val list = (if (clip in shown) shown else listOf(clip)).map { each -> PlayerActivity.Item(each.toVideo(), null).apply { file = each.title; folder = each.folder; isTall = each.isTall } }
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
        sheet.show(listOfNotNull(
            Row("Play", icon = R.drawable.ic_play, onClick = { sheet.close(); play(clip) }),
            if (Memory.position(clip.key) > 0) Row("Start over", icon = R.drawable.ic_reload, onClick = { sheet.close(); Memory.setPosition(clip.key, 0); play(clip) }) else null,
            Row("Share", icon = R.drawable.ic_share, onClick = { sheet.close(); share(listOf(clip)) }),
            *Library.rows(activity, clip.key, sheet, ::redraw).toTypedArray(),
            // As with the bin, Android can ask about a single file from version 11.
            if (Build.VERSION.SDK_INT >= 30) Row("Move to a folder", icon = R.drawable.ic_folder, onClick = { sheet.close(); choosePlace(clip, isCopy = false) }) else null,
            Row("Copy to a folder", "A second file, which takes ${readableSize(clip.size)}", R.drawable.ic_copy, onClick = { sheet.close(); choosePlace(clip, isCopy = true) }),
            // As with the bin, Android can ask about a single file from version 11.
            if (Build.VERSION.SDK_INT >= 30) Row("Rename", icon = R.drawable.ic_text, onClick = { sheet.close(); rename(clip) }) else null,
            Row("Details", icon = R.drawable.ic_film, onClick = { sheet.close(); details(clip) }),
            Row("Select", "Pick several, to share or delete them together", R.drawable.ic_check, onClick = { sheet.close(); clipsPicked.toggle(clip.key) }),
            if (Build.VERSION.SDK_INT >= 30) Row("Move to the bin", "Android asks once more, and keeps it for 30 days", R.drawable.ic_delete, onClick = { sheet.close(); moveToBin(listOf(clip)) }) else null,
        ))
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
                // In one folder, every line would end with the same name.
                else (if (folder == null) clip else clip.copy(folder = "")).describe()
            detail.signs(activity.getColor(R.color.soft), isPrivate = false, isFavourite = Memory.isFavourite(clip.key))
            length?.text = android.text.format.DateUtils.formatElapsedTime(clip.length / 1000).removePrefix("0")
            length?.isVisible = clip.length > 0
            progress.progress = watched
            progress.isVisible = watched > 0
            val isNew = Memory.isNew(clip.key, clip.added)
            fresh.isVisible = isNew
            more.contentDescription = "More for ${clip.title}"
            more.setOnClickListener { more(clip) }
            more.showPick(root, clipsPicked.isOn, clip.key in clipsPicked)
            root.contentDescription = listOfNotNull("${if (clipsPicked.isOn) "" else "Play "}${clip.title}", "new".takeIf { isNew }, clip.length.takeIf { it > 0 }?.let(::readableLength), clip.describe(), "favourite".takeIf { Memory.isFavourite(clip.key) }).joinToString(", ")
            root.setOnClickListener { if (clipsPicked.isOn) clipsPicked.toggle(clip.key) else play(clip, frame) }
            root.setOnLongClickListener { clipsPicked.toggle(clip.key); true }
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
