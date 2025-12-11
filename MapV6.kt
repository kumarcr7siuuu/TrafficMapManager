package org.example.V2

import java.util.PriorityQueue
import java.util.Stack
import kotlin.math.abs
import kotlin.random.Random
import java.util.ArrayDeque

// ============ EXISTING DATA STRUCTURES ============

data class Node(
    val name: String,
    val z_axis: Int
) {
    val connectedNodes: MutableList<Edge> = mutableListOf()

    override fun hashCode(): Int {
        return name.hashCode() * 31 + z_axis
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Node) return false
        return name == other.name && z_axis == other.z_axis
    }
}

data class EdgeQuality(
    var distance: Double,
    var traffic: Double,          // MUTABLE - changes with user density
    val turns: Double,
    val badQuality: Double,
    val lowAvgSpeed: Double,
    val narrowRoad: Double
) {
    fun getTotalScore(): Double {
        return distance + traffic + turns + badQuality + lowAvgSpeed + narrowRoad
    }

    fun isPriorityViolated(trafficThreshold: Double = 7.0, distanceThreshold: Double = 8.5): Boolean {
        if (traffic > trafficThreshold) return true
        if (distance > distanceThreshold) return true
        return false
    }

    override fun toString(): String {
        return "Quality[sum=${String.format("%.2f", getTotalScore())}, " +
                "traffic=${String.format("%.2f", traffic)}, distance=$distance, turns=$turns, " +
                "quality=$badQuality, speed=$lowAvgSpeed, width=$narrowRoad]"
    }
}

data class Edge(
    val from: Node,
    val to: Node? = null,
    val weight: Double,
    val quality: EdgeQuality,
    val baseTraffic: Double = quality.traffic  // Store original traffic value
) {
    fun getEffectiveWeight(): Double {
        if (quality.isPriorityViolated()) {
            return weight * 10.0 + quality.getTotalScore() * 5.0
        }
        return weight + quality.getTotalScore()
    }
}

data class SearchEdge(
    val edge: Edge,
    val totalCost: Double,
    val isForward: Boolean
)

// ============ NEW: USER & TRAFFIC MANAGEMENT ============

data class User(
    val id: Int,
    val trafficLoad: Double = Random.nextDouble(0.05, 0.3),  // Each user contributes 0.05-0.3 traffic
    var currentRoute: List<Node> = emptyList(),
    var currentEdgeIndex: Int = 0,  // Which edge they're currently on
    var progressOnEdge: Double = 0.0,  // 0.0 to 1.0 progress on current edge
    var travelSpeed: Double = Random.nextDouble(0.8, 1.2),  // Speed multiplier
    var isActive: Boolean = true,
    var needsReroute: Boolean = false
) {
    fun getCurrentEdge(): Pair<Node, Node>? {
        if (currentRoute.size < 2 || currentEdgeIndex >= currentRoute.size - 1) return null
        return Pair(currentRoute[currentEdgeIndex], currentRoute[currentEdgeIndex + 1])
    }

    fun hasReachedDestination(): Boolean {
        return currentEdgeIndex >= currentRoute.size - 1
    }
}

class TrafficManager(private val graphRoot: Node) {
    private val edgeTrafficMap = mutableMapOf<String, MutableList<Int>>()  // Edge -> List of UserIDs
    private val users = mutableListOf<User>()
    private var simulationTime = 0.0

    // Statistics
    private val trafficHistory = mutableMapOf<String, MutableList<Double>>()
    private val rerouteCount = mutableMapOf<Int, Int>()

    init {
        // Initialize edge tracking
        val visited = mutableSetOf<Node>()
        val queue = mutableListOf(graphRoot)

        while (queue.isNotEmpty()) {
            val current = queue.removeAt(0)
            if (current in visited) continue
            visited.add(current)

            for (edge in current.connectedNodes) {
                val edgeKey = getEdgeKey(edge.from, edge.to!!)
                edgeTrafficMap[edgeKey] = mutableListOf()
                trafficHistory[edgeKey] = mutableListOf(edge.quality.traffic)
                edge.to.let { queue.add(it) }
            }
        }
    }

    private fun getEdgeKey(from: Node, to: Node): String {
        return "${from.name}->${to.name}"
    }

    private fun findEdge(from: Node, to: Node): Edge? {
        return from.connectedNodes.find { it.to == to }
    }

    // Add user traffic load to edge
    fun addUserToEdge(from: Node, to: Node, userId: Int) {
        val edgeKey = getEdgeKey(from, to)
        val usersList = edgeTrafficMap[edgeKey] ?: return

        if (userId !in usersList) {
            usersList.add(userId)
            updateEdgeTraffic(from, to)
        }
    }

    // Remove user traffic load from edge
    fun removeUserFromEdge(from: Node, to: Node, userId: Int) {
        val edgeKey = getEdgeKey(from, to)
        val usersList = edgeTrafficMap[edgeKey] ?: return

        usersList.remove(userId)
        updateEdgeTraffic(from, to)
    }

    // Update edge traffic based on current users
    private fun updateEdgeTraffic(from: Node, to: Node) {
        val edge = findEdge(from, to) ?: return
        val edgeKey = getEdgeKey(from, to)
        val usersOnEdge = edgeTrafficMap[edgeKey] ?: return

        // Calculate total traffic load from users
        val userTrafficLoad = usersOnEdge.sumOf { userId ->
            users.find { it.id == userId }?.trafficLoad ?: 0.0
        }

        // Update traffic: base + user load, capped at 10.0
        edge.quality.traffic = minOf(10.0, edge.baseTraffic + userTrafficLoad)

        // Record history
        trafficHistory[edgeKey]?.add(edge.quality.traffic)
    }

    // Create new user with route
    fun createUser(startNode: Node, endNode: Node): User {
        val userId = users.size
        val path = PathFinderBidirectional(graphRoot, startNode.name, endNode.name)
        val route = path.mapNotNull { findNodeByName(graphRoot, it) }

        val user = User(
            id = userId,
            currentRoute = route,
            currentEdgeIndex = 0,
            progressOnEdge = 0.0
        )

        users.add(user)
        rerouteCount[userId] = 0

        // Add user to first edge
        if (route.size >= 2) {
            addUserToEdge(route[0], route[1], userId)
        }

        return user
    }

    // Move user along their route
    fun moveUser(user: User, timeStep: Double = 0.1) {
        if (!user.isActive || user.hasReachedDestination()) {
            user.isActive = false
            return
        }

        val currentEdge = user.getCurrentEdge() ?: return
        val (from, to) = currentEdge

        // Progress on current edge (scaled by user speed)
        user.progressOnEdge += timeStep * user.travelSpeed

        // Check if user completed this edge
        if (user.progressOnEdge >= 1.0) {
            // Remove from current edge
            removeUserFromEdge(from, to, user.id)

            // Move to next edge
            user.currentEdgeIndex++
            user.progressOnEdge = 0.0

            // Add to next edge if not at destination
            if (!user.hasReachedDestination()) {
                val nextEdge = user.getCurrentEdge()
                if (nextEdge != null) {
                    addUserToEdge(nextEdge.first, nextEdge.second, user.id)
                } else {
                    // This case should ideally not happen if route logic is sound
                    user.isActive = false
                }
            } else {
                user.isActive = false
            }
        }

        // Check if rerouting is needed (every 10% of edge)
        if (user.progressOnEdge % 0.1 < timeStep && !user.hasReachedDestination()) {
            checkAndReroute(user)
        }
    }

    // Check if user should reroute based on current traffic
    private fun checkAndReroute(user: User) {
        if (user.currentRoute.size < 2) return

        val currentPos = user.currentRoute[user.currentEdgeIndex]
        val destination = user.currentRoute.last()

        // Get new optimal path
        val newPath = PathFinderBidirectional(graphRoot, currentPos.name, destination.name)
        val newRoute = newPath.mapNotNull { findNodeByName(graphRoot, it) }

        // Compare routes (simple heuristic: if new route is significantly different, reroute)
        if (newRoute.size > 0 && shouldReroute(user.currentRoute, newRoute, user.currentEdgeIndex)) {
            println("  [REROUTE] User ${user.id} at ${currentPos.name} -> ${destination.name}")

            // Remove from current edge
            val currentEdge = user.getCurrentEdge()
            if (currentEdge != null) {
                removeUserFromEdge(currentEdge.first, currentEdge.second, user.id)
            }

            // Update route
            user.currentRoute = newRoute
            user.currentEdgeIndex = 0
            user.progressOnEdge = 0.0
            rerouteCount[user.id] = (rerouteCount[user.id] ?: 0) + 1

            // Add to new first edge
            if (newRoute.size >= 2) {
                addUserToEdge(newRoute[0], newRoute[1], user.id)
            }
        }
    }

    private fun shouldReroute(oldRoute: List<Node>, newRoute: List<Node>, currentIndex: Int): Boolean {
        if (currentIndex + 2 >= oldRoute.size) return false

        val nextNodesOld = oldRoute.drop(currentIndex + 1).take(3)
        val nextNodesNew = newRoute.drop(1).take(3)

        // Reroute if next 3 nodes are different
        val differentNodes = nextNodesOld.zip(nextNodesNew).count { it.first != it.second }
        return differentNodes >= 2
    }

    // Simulate all users for one time step
    fun simulateTimeStep(timeStep: Double = 0.1) {
        simulationTime += timeStep

        for (user in users.filter { it.isActive }) {
            moveUser(user, timeStep)
        }
    }

    // Run full simulation
    fun runSimulation(duration: Double = 100.0, timeStep: Double = 0.1) {
        println("\n=== Starting Traffic Simulation ===\n")
        println("Users: ${users.size}\n")
        println("Duration: ${duration}s\n")
        println("Time step: ${timeStep}s\n")

        var steps = 0
        while (simulationTime < duration && users.any { it.isActive }) {
            simulateTimeStep(timeStep)
            steps++

            if (steps % 50 == 0) {
                printSimulationStatus()
            }
        }

        printFinalStatistics()
    }

    private fun printSimulationStatus() {
        val activeUsers = users.count { it.isActive }
        val completedUsers = users.count { !it.isActive && it.hasReachedDestination() }

        println("[Time: ${String.format("%.1f", simulationTime)}s] Active: $activeUsers | Completed: $completedUsers")
    }

    fun printFinalStatistics() {
        println("\n=== Final Simulation Statistics ===\n")
        println("Total simulation time: ${String.format("%.1f", simulationTime)}s")
        println("Total users: ${users.size}\n")
        println("Completed journeys: ${users.count { it.hasReachedDestination() }}\n")
        println("Total reroutes: ${rerouteCount.values.sum()}\n")
        println("Avg reroutes per user: ${String.format("%.2f", rerouteCount.values.average())}\n")

        // Find most congested edges
        println("\n=== Most Congested Edges ===\n")
        val avgTraffic = trafficHistory.mapValues { (_, history) ->
            history.average()
        }.entries.sortedByDescending { it.value }.take(10)

        avgTraffic.forEachIndexed { index, (edge, traffic) ->
            println("${index + 1}. $edge: Avg Traffic = ${String.format("%.2f", traffic)}")
        }

        // Peak traffic times
        println("\n=== Peak Traffic Edges ===\n")
        val peakTraffic = trafficHistory.mapValues { (_, history) ->
            history.maxOrNull() ?: 0.0
        }.entries.sortedByDescending { it.value }.take(10)

        peakTraffic.forEachIndexed { index, (edge, traffic) ->
            println("${index + 1}. $edge: Peak Traffic = ${String.format("%.2f", traffic)}")
        }
    }

    fun getUsers() = users.toList()
}

// ============ HELPER FUNCTIONS ============

fun findNodeByName(start: Node, name: String): Node? {
    val visited = mutableSetOf<Node>()
    val queue = mutableListOf(start)

    while (queue.isNotEmpty()) {
        val current = queue.removeAt(0)
        if (current in visited) continue
        visited.add(current)

        if (current.name == name) return current

        for (edge in current.connectedNodes) {
            edge.to?.let { queue.add(it) }
        }
    }
    return null
}

fun findMaxZAxis(start: Node): Int {
    val visited = mutableSetOf<Node>()
    val queue = mutableListOf(start)
    var maxZ = start.z_axis

    while (queue.isNotEmpty()) {
        val current = queue.removeAt(0)
        if (current in visited) continue
        visited.add(current)

        if (current.z_axis > maxZ) {
            maxZ = current.z_axis
        }

        for (edge in current.connectedNodes) {
            edge.to?.let { queue.add(it) }
        }
    }
    return maxZ
}

fun reverseHeuristic(node: Node, maxZ: Int): Int {
    return abs(maxZ - node.z_axis)
}

fun PathFinderBidirectional(graphRoot: Node, startNodeName: String, destinationName: String): List<String> {
    val startNode = findNodeByName(graphRoot, startNodeName)
    val destinationNode = findNodeByName(graphRoot, destinationName)

    if (startNode == null || destinationNode == null) {
        return emptyList()
    }

    if (startNode.name == destinationName) {
        return listOf(startNode.name)
    }

    val maxZ = findMaxZAxis(startNode)

    val forwardVisited = mutableSetOf<Node>()
    val forwardParent = mutableMapOf<Node, Node>()
    val forwardCost = mutableMapOf<Node, Double>()

    val backwardVisited = mutableSetOf<Node>()
    val backwardParent = mutableMapOf<Node, Node>()
    val backwardCost = mutableMapOf<Node, Double>()

    val forwardPQ = PriorityQueue<SearchEdge>(compareBy { it.totalCost })
    val backwardPQ = PriorityQueue<SearchEdge>(compareBy { it.totalCost })

    forwardVisited.add(startNode)
    forwardCost[startNode] = 0.0
    for (edge in startNode.connectedNodes) {
        if (edge.to != null) {
            val effectiveWeight = edge.getEffectiveWeight()
            forwardPQ.add(SearchEdge(edge, effectiveWeight, true))
        }
    }

    backwardVisited.add(destinationNode)
    backwardCost[destinationNode] = 0.0
    for (edge in destinationNode.connectedNodes) {
        if (edge.to != null) {
            val effectiveWeight = edge.getEffectiveWeight()
            val reverseCost = effectiveWeight - edge.to.z_axis + reverseHeuristic(edge.to, maxZ)
            backwardPQ.add(SearchEdge(edge, reverseCost, false))
        }
    }

    var meetingNode: Node? = null

    while (forwardPQ.isNotEmpty() || backwardPQ.isNotEmpty()) {
        if (forwardPQ.isNotEmpty()) {
            val current = forwardPQ.poll()

            if (current.edge.to !in forwardVisited) {
                forwardVisited.add(current.edge.to!!)
                forwardParent[current.edge.to] = current.edge.from
                val actualEdgeCost = current.edge.weight - current.edge.to.z_axis
                forwardCost[current.edge.to] = (forwardCost[current.edge.from] ?: 0.0) + actualEdgeCost

                if (current.edge.to in backwardVisited) {
                    meetingNode = current.edge.to
                    break
                }

                for (edge in current.edge.to.connectedNodes) {
                    if (edge.to != null && edge.to !in forwardVisited) {
                        val effectiveWeight = edge.getEffectiveWeight()
                        val cost = forwardCost[current.edge.to]!! + effectiveWeight
                        forwardPQ.add(SearchEdge(edge, cost, true))
                    }
                }
            }
        }

        if (backwardPQ.isNotEmpty()) {
            val current = backwardPQ.poll()

            if (current.edge.to !in backwardVisited) {
                backwardVisited.add(current.edge.to!!)
                backwardParent[current.edge.to] = current.edge.from
                val actualEdgeCost = current.edge.weight - reverseHeuristic(current.edge.to, maxZ)
                backwardCost[current.edge.to] = (backwardCost[current.edge.from] ?: 0.0) + actualEdgeCost

                if (current.edge.to in forwardVisited) {
                    meetingNode = current.edge.to
                    break
                }

                for (edge in current.edge.to.connectedNodes) {
                    if (edge.to != null && edge.to !in backwardVisited) {
                        val effectiveWeight = edge.getEffectiveWeight()
                        val reverseCost = backwardCost[current.edge.to]!! + effectiveWeight -
                                edge.to.z_axis + reverseHeuristic(edge.to, maxZ)
                        backwardPQ.add(SearchEdge(edge, reverseCost, false))
                    }
                }
            }
        }
    }

    val path = Stack<Node>()

    if (meetingNode != null) {
        val forwardPath = mutableListOf<Node>()
        var current: Node? = meetingNode
        while (current != null) {
            forwardPath.add(current)
            current = forwardParent[current]
        }
        forwardPath.reverse()

        val backwardPath = mutableListOf<Node>()
        current = backwardParent[meetingNode]
        while (current != null) {
            backwardPath.add(current)
            current = backwardParent[current]
        }

        for (node in forwardPath) {
            path.push(node)
        }
        for (node in backwardPath) {
            path.push(node)
        }
    }

    return path.toList().map { it.name }
}

// ============ GRAPH CREATION ============

fun createMockGraph(): Node {
    val CityCenter = Node("City_Center", z_axis = 15)
    val MainSquare = Node("Main_Square", z_axis = 12)
    val TrainStation = Node("Train_Station", z_axis = 10)
    val BusTerminal = Node("Bus_Terminal", z_axis = 8)
    val FinancialHub = Node("Financial_Hub", z_axis = 18)
    val TechPark = Node("Tech_Park", z_axis = 14)
    val OfficeComplex = Node("Office_Complex", z_axis = 16)
    val NorthResidential = Node("North_Residential", z_axis = 5)
    val SouthResidential = Node("South_Residential", z_axis = 4)
    val EastSuburb = Node("East_Suburb", z_axis = 3)
    val WestSuburb = Node("West_Suburb", z_axis = 3)
    val MallDistrict = Node("Mall_District", z_axis = 7)
    val MarketArea = Node("Market_Area", z_axis = 6)
    val ShoppingStreet = Node("Shopping_Street", z_axis = 8)
    val IndustrialZone = Node("Industrial_Zone", z_axis = 2)
    val Airport = Node("Airport", z_axis = 20)
    val CargoHub = Node("Cargo_Hub", z_axis = 4)
    val CentralPark = Node("Central_Park", z_axis = 5)
    val Riverfront = Node("Riverfront", z_axis = 1)
    val Stadium = Node("Stadium", z_axis = 10)
    val University = Node("University", z_axis = 8)
    val Hospital = Node("Hospital", z_axis = 9)
    val SchoolDistrict = Node("School_District", z_axis = 6)
    val HighwayNorth = Node("Highway_North", z_axis = 22)
    val HighwaySouth = Node("Highway_South", z_axis = 20)
    val HighwayEast = Node("Highway_East", z_axis = 21)

    fun Connect(
        src: Node, dest: Node, weight: Double, distance: Double,
        traffic: Double, turns: Double, badQuality: Double,
        lowAvgSpeed: Double, narrowRoad: Double
    ) {
        val quality = EdgeQuality(distance, traffic, turns, badQuality, lowAvgSpeed, narrowRoad)
        val qualityBack = EdgeQuality(distance, traffic, turns, badQuality, lowAvgSpeed, narrowRoad)

        val edge = Edge(src, dest, weight + dest.z_axis, quality)
        val edgeBack = Edge(dest, src, weight + src.z_axis, qualityBack)

        dest.connectedNodes.add(edgeBack)
        src.connectedNodes.add(edge)
    }

    // [All your existing Connect() calls here - keeping them as-is]
    Connect(CityCenter, MainSquare, 2.0, 4.0, 8.5, 3.0, 4.0, 7.0, 5.0)
    Connect(CityCenter, FinancialHub, 3.0, 5.0, 9.0, 4.0, 3.0, 8.0, 6.0)
    Connect(CityCenter, TrainStation, 2.5, 4.5, 7.5, 2.0, 3.0, 6.0, 4.0)
    Connect(MainSquare, BusTerminal, 1.5, 3.0, 6.0, 2.0, 2.0, 5.0, 3.0)
    Connect(FinancialHub, TechPark, 4.0, 6.0, 8.0, 3.0, 2.0, 7.0, 4.0)
    Connect(FinancialHub, OfficeComplex, 2.0, 4.0, 9.5, 5.0, 3.0, 8.5, 5.0)
    Connect(TechPark, OfficeComplex, 3.0, 5.0, 7.0, 3.0, 2.0, 6.0, 3.0)
    Connect(OfficeComplex, MainSquare, 2.5, 4.5, 8.0, 4.0, 3.0, 7.5, 4.0)
    Connect(NorthResidential, University, 3.0, 5.0, 3.0, 2.0, 2.0, 3.0, 2.0)
    Connect(SouthResidential, SchoolDistrict, 2.5, 4.0, 4.0, 2.0, 3.0, 4.0, 3.0)
    Connect(EastSuburb, CentralPark, 4.0, 6.0, 2.0, 1.0, 1.0, 2.0, 2.0)
    Connect(WestSuburb, Riverfront, 3.5, 5.5, 2.5, 1.0, 2.0, 2.5, 2.0)
    Connect(MallDistrict, ShoppingStreet, 2.0, 3.5, 7.0, 3.0, 3.0, 6.0, 4.0)
    Connect(MarketArea, MallDistrict, 2.5, 4.0, 8.0, 4.0, 5.0, 7.0, 6.0)
    Connect(ShoppingStreet, MainSquare, 3.0, 5.0, 7.5, 3.0, 3.0, 6.5, 4.0)
    Connect(MarketArea, BusTerminal, 2.0, 3.5, 6.5, 3.0, 4.0, 6.0, 5.0)
    Connect(IndustrialZone, CargoHub, 5.0, 7.0, 5.0, 1.0, 3.0, 4.0, 3.0)
    Connect(CargoHub, Airport, 6.0, 8.0, 4.0, 2.0, 2.0, 3.0, 2.0)
    Connect(Airport, HighwayEast, 4.0, 6.0, 5.0, 1.0, 1.0, 2.0, 1.0)
    Connect(IndustrialZone, HighwaySouth, 5.0, 7.0, 6.0, 2.0, 3.0, 5.0, 3.0)
    Connect(CentralPark, Riverfront, 3.0, 5.0, 2.0, 2.0, 1.0, 2.0, 3.0)
    Connect(CentralPark, Stadium, 2.5, 4.0, 4.0, 2.0, 2.0, 3.0, 3.0)
    Connect(Stadium, TrainStation, 2.0, 3.5, 6.0, 2.0, 2.0, 5.0, 3.0)
    Connect(Hospital, University, 3.0, 5.0, 5.0, 3.0, 2.0, 5.0, 3.0)
    Connect(University, TechPark, 2.5, 4.0, 4.0, 2.0, 2.0, 3.0, 2.0)
    Connect(SchoolDistrict, NorthResidential, 2.0, 3.5, 5.0, 2.0, 2.0, 4.0, 3.0)
    Connect(Hospital, CityCenter, 3.5, 5.5, 6.5, 3.0, 2.0, 6.0, 4.0)
    Connect(HighwayNorth, NorthResidential, 4.0, 6.0, 6.0, 2.0, 2.0, 4.0, 2.0)
    Connect(HighwaySouth, SouthResidential, 4.5, 6.5, 6.5, 2.0, 3.0, 5.0, 2.0)
    Connect(HighwayEast, EastSuburb, 5.0, 7.0, 5.0, 1.0, 2.0, 3.0, 2.0)
    Connect(HighwayNorth, FinancialHub, 3.0, 5.0, 7.0, 2.0, 2.0, 5.0, 3.0)
    Connect(NorthResidential, EastSuburb, 6.0, 8.0, 3.0, 3.0, 4.0, 3.0, 4.0)
    Connect(SouthResidential, WestSuburb, 5.5, 7.5, 2.5, 2.0, 3.0, 2.5, 3.0)
    Connect(EastSuburb, MallDistrict, 4.0, 6.0, 5.0, 3.0, 3.0, 4.0, 3.0)
    Connect(WestSuburb, MarketArea, 4.5, 6.5, 6.0, 4.0, 5.0, 6.0, 5.0)
    Connect(TrainStation, University, 3.5, 5.5, 5.5, 3.0, 3.0, 5.0, 4.0)
    Connect(BusTerminal, Hospital, 4.0, 6.0, 6.0, 3.0, 3.0, 6.0, 4.0)
    Connect(Stadium, MallDistrict, 3.0, 5.0, 5.0, 2.0, 2.0, 4.0, 3.0)
    Connect(Riverfront, IndustrialZone, 5.0, 7.0, 3.0, 2.0, 4.0, 3.0, 4.0)
    Connect(CityCenter, Airport, 8.0, 9.0, 3.0, 1.0, 1.0, 2.0, 1.0)
    Connect(FinancialHub, Airport, 7.0, 8.5, 3.5, 1.0, 1.0, 2.0, 1.0)

    return CityCenter
}

fun generateDotFile(graphRoot: Node, filename: String) {
    val dotContent = StringBuilder()
    dotContent.append("digraph G {\n")
    dotContent.append("  rankdir=LR;\n") // Left to right layout

    val visitedNodes = mutableSetOf<Node>()
    val queue = ArrayDeque<Node>()

    queue.add(graphRoot)
    visitedNodes.add(graphRoot)

    while (queue.isNotEmpty()) {
        val currentNode = queue.removeFirst()

        // Add node (with z_axis as label)
        dotContent.append("  \"${currentNode.name}\" [label=\"${currentNode.name}\\nZ=${currentNode.z_axis}\"];\n")

        for (edge in currentNode.connectedNodes) {
            val toNode = edge.to
            if (toNode != null) {
                // Add edge with weight and quality info
                dotContent.append("  \"${currentNode.name}\" -> \"${toNode.name}\" [label=\"W: ${String.format("%.1f", edge.weight)}, T: ${String.format("%.1f", edge.quality.traffic)}\"];\n")
                if (toNode !in visitedNodes) {
                    visitedNodes.add(toNode)
                    queue.add(toNode)
                }
            }
        }
    }
    dotContent.append("}\n")
    java.io.File(filename).writeText(dotContent.toString())
    println("Generated Graphviz DOT file: $filename")
}

// ============ MAIN SIMULATION ============

fun main() {
    println("=== Real-Time Traffic Simulation System ===\n")

    // Create graph
    val graphRoot = createMockGraph()

    // Get all nodes for random selection
    val allNodes = mutableListOf<Node>()
    val visited = mutableSetOf<Node>()
    val queue = mutableListOf(graphRoot)

    while (queue.isNotEmpty()) {
        val current = queue.removeAt(0)
        if (current in visited) continue
        visited.add(current)
        allNodes.add(current)

        for (edge in current.connectedNodes) {
            edge.to?.let { queue.add(it) }
        }
    }

    println("Total nodes in graph: ${allNodes.size}")

    // Generate Graphviz DOT file
    generateDotFile(graphRoot, "graph.dot")

    // Initialize traffic manager
    val trafficManager = TrafficManager(graphRoot)

    // Create 100 users with random routes
    println("\n=== Creating 100 Users ===\n")
    val userCount = 100

    for (i in 0 until userCount) {
        // Random start and end nodes (ensure they're different)
        val startNode = allNodes.random()
        var endNode = allNodes.random()

        // Ensure start != end
        while (endNode == startNode) {
            endNode = allNodes.random()
        }

        val user = trafficManager.createUser(startNode, endNode)

        if (i < 10) {  // Print first 10 users
            println("User ${user.id}: ${startNode.name} -> ${endNode.name} | Load: ${String.format("%.2f", user.trafficLoad)}")
        }
    }

    println("... (${userCount - 10} more users)")

    // Run simulation
    trafficManager.runSimulation(duration = 200.0, timeStep = 0.1)

    // Additional analysis
    println("\n=== User Journey Analysis ===\n")
    val users = trafficManager.getUsers()
    val completedUsers = users.filter { it.hasReachedDestination() }
    val averageRouteLength = completedUsers.map { it.currentRoute.size }.average()

    println("Average route length: ${String.format("%.2f", averageRouteLength)} nodes")
    println("Completion rate: ${String.format("%.1f", (completedUsers.size.toDouble() / users.size) * 100)}%")

    // Sample user journeys
    println("\n=== Sample User Journeys ===\n")
    completedUsers.take(5).forEachIndexed { index, user ->
        println("User ${user.id}: ${user.currentRoute.first().name} -> ${user.currentRoute.last().name}")
        println("  Route: ${user.currentRoute.joinToString(" -> ") { it.name }}")
    }
}