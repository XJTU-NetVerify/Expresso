package controlplane.process.bgp;

import static org.junit.Assert.assertEquals;

import bdd.BddManager;
import controlplane.network.Interface;
import controlplane.network.InterfaceName;
import controlplane.network.Router;
import controlplane.network.VirtualRouter;
import controlplane.route.BgpRoute;
import controlplane.route.builder.BgpRouteBuilder;
import controlplane.route.builder.ConnectedRouteBuilder;
import datamodel.aspath.AsPath;
import datamodel.ipv4.Ip;
import datamodel.ipv4.Prefix;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Vector;
import main.Controller;
import org.junit.Test;

public class BgpRoutingProcessTest {

  @Test
  public void guardedWithdrawalReplacesPreviouslySelectedRoute() {
    Controller.pushBDDManager(new BddManager());

    VirtualRouter vrf = new VirtualRouter(new Router("c"), "default");
    BgpRoutingProcess process =
        BgpRoutingProcess.builder()
            .setVirtualRouter(vrf)
            .setNeighbors(new HashSet<>())
            .setNetworks(new HashMap<>())
            .setPreference(new int[] {20, 200, 200})
            .setDefaultLocalPreference(100)
            .setMaxLoadBalancingIbgp(1)
            .setMaxLoadBalancingEbgp(1)
            .setImports(new HashSet<>())
            .setAggregations(new Vector<>())
            .build();
    Interface nextHopInterface =
        Interface.builder()
            .setInterfaceName(new InterfaceName("c", "to-a"))
            .setType(Interface.InterfaceType.PHYSICAL)
            .build();
    vrf.getGlobalRib()
        .simpleInsert(
            new ConnectedRouteBuilder()
                .setPrefixesBdd(
                    Controller.bddManager
                        .getBddPrefixWrapper()
                        .encodePrefix(Prefix.of("10.0.2.0/30")))
                .setNextHopIp(Ip.AUTO)
                .setNextHopInterface(nextHopInterface)
                .build());

    int prefixBdd =
        Controller.bddManager
            .getBddPrefixWrapper()
            .encodePrefix(Prefix.of("10.0.1.0/30"));
    BgpRoute fromA =
        new BgpRouteBuilder()
            .setPrefixesBdd(prefixBdd)
            .setNextHopIp(Ip.of("10.0.2.1"))
            .setType(BgpRoute.BgpRouteType.FROM_EBGP_NEIGHBOR)
            .setAsPath(AsPath.ofSingletonAsSets(64496L))
            .build();
    BgpRoute fromBViaA =
        fromA.toBuilder().setAsPath(AsPath.ofSingletonAsSets(64496L, 64497L)).build();

    // C learns A's route before A switches to B's route.
    process.inQueue.add(fromA);
    process.updateRib();
    assertEquals(fromA.getAsPath(), process.getRib().getAllRoutes().get(0).getAsPath());

    // A withdraws its old route under guard false and advertises B's route under guard true.
    process.inQueue.add(fromA.toBuilder().setPrefixesBdd(0).build());
    process.inQueue.add(fromBViaA);
    process.updateRib();

    List<BgpRoute> routes = process.getRib().getAllRoutes();
    assertEquals(1, routes.size());
    assertEquals(fromBViaA.getAsPath(), routes.get(0).getAsPath());
    assertEquals(prefixBdd, routes.get(0).getPrefixesBdd());
  }
}
