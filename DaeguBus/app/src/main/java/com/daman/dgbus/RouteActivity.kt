package com.daman.dgbus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RouteActivity : AppCompatActivity() {
    companion object {
        private const val REFRESH_MS = 15_000L
        fun intent(c: Context, r: Api.Route): Intent =
            Intent(c, RouteActivity::class.java).putExtra("route", r.toJson().toString())
    }

    private lateinit var route: Api.Route
    private lateinit var list: RecyclerView
    private lateinit var lm: LinearLayoutManager
    private lateinit var status: TextView
    private lateinit var count: TextView
    private lateinit var updated: TextView
    private lateinit var fav: TextView
    private val adapter = StopAdapter()
    private var stops: List<Api.Stop> = emptyList()
    private var loop: Job? = null
    private var jumpedOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_route)
        route = Api.Route.fromJson(JSONObject(intent.getStringExtra("route") ?: "{}"))

        list = findViewById(R.id.list)
        lm = LinearLayoutManager(this)
        list.layoutManager = lm
        list.adapter = adapter
        status = findViewById(R.id.status)
        count = findViewById(R.id.count)
        updated = findViewById(R.id.updated)
        fav = findViewById(R.id.fav)

        findViewById<TextView>(R.id.title).text = route.no
        findViewById<TextView>(R.id.path).text = "${route.start}  →  ${route.end}"
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.refresh).setOnClickListener { lifecycleScope.launch { loadBuses() } }
        findViewById<View>(R.id.jump).setOnClickListener { jumpToBus() }
        fav.setOnClickListener {
            Prefs.toggleFavorite(this, route)
            renderFav()
        }
        renderFav()
        count.text = "불러오는 중..."
    }

    override fun onResume() {
        super.onResume()
        loop = lifecycleScope.launch {
            if (stops.isEmpty()) loadStops()
            while (isActive) {
                loadBuses()
                delay(REFRESH_MS)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        loop?.cancel()
    }

    private fun renderFav() {
        val on = Prefs.isFavorite(this, route.id)
        fav.text = if (on) "즐겨찾기 해제" else "즐겨찾기"
        fav.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF111111.toInt())
        fav.setBackgroundResource(if (on) R.drawable.pill else R.drawable.pill_outline)
    }

    private fun setStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private suspend fun loadStops() {
        try {
            stops = withContext(Dispatchers.IO) { Api.stops(Prefs.key(this@RouteActivity), route.id) }
            adapter.setStops(stops)
            setStatus(if (stops.isEmpty()) "정류장 정보를 받지 못했어요." else "")
        } catch (e: Exception) {
            setStatus(Api.message(e))
        }
    }

    private suspend fun loadBuses() {
        try {
            val buses = withContext(Dispatchers.IO) { Api.buses(Prefs.key(this@RouteActivity), route.id) }
            adapter.setBuses(buses)
            count.text = if (buses.isEmpty()) "지금 운행 중인 버스 없음" else "운행 중 ${buses.size}대"
            updated.text = SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(Date()) + " 기준 · 15초마다 갱신"
            if (stops.isNotEmpty()) setStatus("")
            if (!jumpedOnce && buses.isNotEmpty() && stops.isNotEmpty()) {
                jumpedOnce = true
                jumpToBus()
            }
        } catch (e: Exception) {
            count.text = "위치를 불러오지 못했어요"
            updated.text = ""
            setStatus(Api.message(e))
        }
    }

    // 다음 버스가 있는 정류장으로 순환 이동
    private fun jumpToBus() {
        val positions = adapter.busPositions()
        if (positions.isEmpty()) return
        val current = lm.findFirstVisibleItemPosition()
        val target = positions.firstOrNull { it > current + 1 } ?: positions.first()
        lm.scrollToPositionWithOffset(target, (120 * resources.displayMetrics.density).toInt())
    }
}

class StopAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var stops: List<Api.Stop> = emptyList()
    private var busesByOrd: Map<Int, List<Api.Bus>> = emptyMap()

    fun setStops(s: List<Api.Stop>) {
        stops = s
        notifyDataSetChanged()
    }

    fun setBuses(b: List<Api.Bus>) {
        // nodeord가 없으면 nodeid로 정류장 순서를 찾는다
        val ordById = stops.associate { it.id to it.ord }
        busesByOrd = b.groupBy { bus -> if (bus.ord > 0) bus.ord else ordById[bus.nodeId] ?: -1 }
        notifyDataSetChanged()
    }

    fun busPositions(): List<Int> =
        stops.indices.filter { busesByOrd.containsKey(stops[it].ord) }

    override fun getItemCount() = stops.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_stop, parent, false)
        return object : RecyclerView.ViewHolder(v) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val v = holder.itemView
        val s = stops[position]
        val d = v.resources.displayMetrics.density

        v.findViewById<TextView>(R.id.name).text = s.name
        v.findViewById<TextView>(R.id.sub).text =
            listOf("${s.ord}번째", s.no.takeIf { it.isNotBlank() }?.let { "정류장 $it" })
                .filterNotNull().joinToString(" · ")

        val prev = stops.getOrNull(position - 1)
        v.findViewById<TextView>(R.id.turn).visibility =
            if (prev != null && prev.updown.isNotBlank() && s.updown.isNotBlank() && prev.updown != s.updown)
                View.VISIBLE else View.GONE

        val buses = busesByOrd[s.ord].orEmpty()
        val dot = v.findViewById<View>(R.id.dot)
        val size = ((if (buses.isEmpty()) 10 else 22) * d).toInt()
        dot.layoutParams = dot.layoutParams.apply { width = size; height = size }
        dot.setBackgroundResource(if (buses.isEmpty()) R.drawable.dot_stop else R.drawable.dot_bus)

        v.findViewById<TextView>(R.id.bus).apply {
            if (buses.isEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = buses.joinToString("  ") { it.vehicleNo.ifBlank { "버스" } }
            }
        }
        v.findViewById<TextView>(R.id.name).paint.isFakeBoldText = buses.isNotEmpty()
    }
}
