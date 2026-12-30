package net.jarvis.agent.core

class ToolRegistry {

    private val tools = LinkedHashMap<String, Tool>()

    fun register(tool: Tool) {
        val id = tool.spec.id
        require(!tools.containsKey(id)) { "Инструмент уже зарегистрирован: " + id }
        tools[id] = tool
    }

    fun byId(id: String): Tool? = tools[id]

    fun all(): List<Tool> = tools.values.toList()

    fun ids(): Set<String> = tools.keys.toSet()

    fun size(): Int = tools.size
}
