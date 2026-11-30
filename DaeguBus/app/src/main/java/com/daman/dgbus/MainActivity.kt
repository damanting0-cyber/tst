package com.daman.dgbus

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var input: EditText
    private lateinit var status: TextView
    private val adapter = RouteAdapter { r -> startActivity(RouteActivity.intent(this, r)) }
    private var results: List<Api.Route> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        input = findViewById(R.id.input)
        status = findViewById(R.id.status)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }
        findViewById<View>(R.id.btnSearch).setOnClickListener { search() }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { search(); true } else false
        }
        findViewById<View>(R.id.btnKey).setOnClickListener { KeyDialog.show(this) { render() } }
        if (Prefs.key(this).isBlank()) KeyDialog.show(this) { render() }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun setStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun render() {
        val rows = mutableListOf<Row>()
        val favs = Prefs.favorites(this)
        if (favs.isNotEmpty()) {
            rows += Row.Header("즐겨찾기")
            favs.forEach { rows += Row.Item(it) }
        }
        if (results.isNotEmpty()) {
            rows += Row.Header("검색 결과 ${results.size}개")
            results.forEach { rows += Row.Item(it) }
        }
        if (rows.isEmpty() && status.visibility == View.GONE) {
            setStatus("노선 번호를 검색하면 실시간 버스 위치를 볼 수 있어요.")
        }
        adapter.submit(rows)
    }

    private fun search() {
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        val key = Prefs.key(this)
        if (key.isBlank()) { KeyDialog.show(this) { render() }; return }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
        setStatus("검색 중...")
        lifecycleScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Api.searchRoutes(key, q) }
                results = r
                setStatus(if (r.isEmpty()) "'$q' 노선을 찾지 못했어요." else "")
            } catch (e: Exception) {
                results = emptyList()
                setStatus(Api.message(e))
            }
            render()
        }
    }
}

sealed class Row {
    data class Header(val title: String) : Row()
    data class Item(val route: Api.Route) : Row()
}

class RouteAdapter(private val onClick: (Api.Route) -> Unit) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<Row> = emptyList()

    fun submit(r: List<Row>) {
        rows = r
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        val v = inf.inflate(if (viewType == 0) R.layout.item_header else R.layout.item_route, parent, false)
        return object : RecyclerView.ViewHolder(v) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val v = holder.itemView
        when (val row = rows[position]) {
            is Row.Header -> (v as TextView).text = row.title
            is Row.Item -> {
                val r = row.route
                v.findViewById<TextView>(R.id.no).text = r.no
                v.findViewById<TextView>(R.id.type).apply {
                    text = r.type
                    visibility = if (r.type.isBlank()) View.GONE else View.VISIBLE
                }
                v.findViewById<TextView>(R.id.path).text = "${r.start}  →  ${r.end}"
                v.findViewById<TextView>(R.id.time).apply {
                    text = if (r.first.isNotBlank()) "첫차 ${r.first} · 막차 ${r.last}" else ""
                    visibility = if (r.first.isBlank()) View.GONE else View.VISIBLE
                }
                v.setOnClickListener { onClick(r) }
            }
        }
    }
}
