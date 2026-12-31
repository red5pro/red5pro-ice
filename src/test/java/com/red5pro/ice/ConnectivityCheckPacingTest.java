/* See LICENSE.md for license information */
package com.red5pro.ice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.lang.management.ManagementFactory;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.sun.management.OperatingSystemMXBean;

/**
 * Tests which pairs the connectivity check pacer selects, when it stops and when it is started again.
 */
public class ConnectivityCheckPacingTest {

    /** Longer than the default window of 3 seconds in which a pacer starts new checks. */
    private static final long AFTER_CHECK_WINDOW = 3500;

    private static final int BINDING_REQUEST = 0x0001;

    private Agent agent;

    private IceMediaStream stream;

    @Before
    public void setUp() {
        agent = new Agent();
        agent.setControlling(true);
        stream = agent.createMediaStream("media-0");
        stream.setRemoteUfrag("remoteufrag");
        stream.setRemotePassword("remotepasswordremotepassword");
    }

    @After
    public void tearDown() {
        agent.free();
    }

    @Test
    public void testWaitingMaskedTcpPairIsNotSelected() throws Exception {
        CandidatePair masked = createTcpPair(CandidateTcpType.ACTIVE, 9);
        masked.setStateWaiting();
        stream.addToCheckList(masked);
        assertNull(stream.getCheckList().getNextOrdinaryPairToCheck());
        assertEquals("The peer may still connect to us", CandidatePairState.WAITING, masked.getState());
    }

    @Test
    public void testFrozenMaskedTcpPairIsNotSelected() throws Exception {
        CandidatePair masked = createTcpPair(CandidateTcpType.ACTIVE, 9);
        stream.addToCheckList(masked);
        assertNull(stream.getCheckList().getNextOrdinaryPairToCheck());
        assertEquals(CandidatePairState.FROZEN, masked.getState());
    }

    @Test
    public void testPassiveTcpPairOnDiscardPortIsSelected() throws Exception {
        CandidatePair passive = createTcpPair(CandidateTcpType.PASSIVE, 9);
        passive.setStateWaiting();
        stream.addToCheckList(passive);
        assertSame(passive, stream.getCheckList().getNextOrdinaryPairToCheck());
    }

    @Test
    public void testAgentWithOnlyMaskedTcpPairIsIdle() throws Exception {
        Component component = createTcpPair(CandidateTcpType.ACTIVE, 9).getParentComponent();
        TransportAddress address = new TransportAddress(InetAddress.getByName("198.51.100.1"), 9, Transport.TCP);
        RemoteCandidate remote = new RemoteCandidate(address, component, CandidateType.HOST_CANDIDATE, "1", 1518280447L, null);
        remote.setTcpType(CandidateTcpType.ACTIVE);
        component.addRemoteCandidate(remote);
        agent.startConnectivityEstablishment();
        assertFalse("The masked pair must be on the check list", stream.getCheckList().isEmpty());
        Thread.sleep(500);
        double running = coresInUse();
        assertTrue("Cores in use while waiting for the peer: " + running, running < 0.5);
        agent.free();
        double freed = coresInUse();
        assertTrue("Cores in use after the agent was freed: " + freed, freed < 0.5);
    }

    @Test
    public void testStopEndsDrainOfOrdinaryChecks() throws Exception {
        EndlessCheckList checkList = new EndlessCheckList(stream, createTcpPair(CandidateTcpType.ACTIVE, 9));
        ConnectivityCheckClient client = new ConnectivityCheckClient(agent);
        client.startChecks(checkList);
        checkList.awaitSelection();
        client.stop();
        checkList.assertSelectionStops();
    }

    @Test
    public void testFreeEndsDrainOfOrdinaryChecks() throws Exception {
        EndlessCheckList checkList = new EndlessCheckList(stream, createTcpPair(CandidateTcpType.ACTIVE, 9));
        new ConnectivityCheckClient(agent).startChecks(checkList);
        checkList.awaitSelection();
        agent.free();
        checkList.assertSelectionStops();
    }

    @Test
    public void testCheckTriggeredAfterWindowIsSent() throws Exception {
        LocalCandidate local = createUdpCandidate();
        try (DatagramSocket peer = startWithSilentPeer(local)) {
            Set<String> ordinaryChecks = receiveBindingRequests(peer, AFTER_CHECK_WINDOW);
            assertFalse("No ordinary check was sent", ordinaryChecks.isEmpty());
            triggerCheckFrom(peer, local);
            assertNewCheckReceived(peer, ordinaryChecks);
        }
    }

    @Test
    public void testNominationAfterWindowIsSent() throws Exception {
        LocalCandidate local = createUdpCandidate();
        try (DatagramSocket peer = startWithSilentPeer(local)) {
            Set<String> ordinaryChecks = receiveBindingRequests(peer, AFTER_CHECK_WINDOW);
            assertFalse("No ordinary check was sent", ordinaryChecks.isEmpty());
            agent.nominate(agent.findCandidatePair(local.getTransportAddress(), addressOf(peer)));
            assertNewCheckReceived(peer, ordinaryChecks);
        }
    }

    @Test
    public void testIceLiteDoesNotSendTriggeredCheck() throws Exception {
        agent.setIceLite(true);
        LocalCandidate local = createUdpCandidate();
        try (DatagramSocket peer = startWithSilentPeer(local)) {
            triggerCheckFrom(peer, local);
            assertNull("An ICE-lite agent must not send checks", receiveBindingRequest(peer, 500));
        }
    }

    private CandidatePair createTcpPair(CandidateTcpType remoteTcpType, int remotePort) throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        Component component = agent.createComponent(stream, Transport.TCP, port, port, port + 100);
        TransportAddress address = new TransportAddress(InetAddress.getByName("198.51.100.1"), remotePort, Transport.TCP);
        RemoteCandidate remote = new RemoteCandidate(address, component, CandidateType.HOST_CANDIDATE, "1", 1518280447L, null);
        remote.setTcpType(remoteTcpType);
        return agent.createCandidatePair(component.getLocalCandidates().get(0), remote);
    }

    /**
     * Returns the average number of cores used by this process during one second.
     */
    private static double coresInUse() throws InterruptedException {
        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long cpu = os.getProcessCpuTime();
        long wall = System.nanoTime();
        Thread.sleep(1000);
        return (double) (os.getProcessCpuTime() - cpu) / (System.nanoTime() - wall);
    }

    private LocalCandidate createUdpCandidate() throws Exception {
        int port;
        try (DatagramSocket free = new DatagramSocket(0)) {
            port = free.getLocalPort();
        }
        Component component = agent.createComponent(stream, Transport.UDP, port, port, port + 100);
        LocalCandidate local = component.getLocalCandidates().stream()
                .filter(c -> c.getType() == CandidateType.HOST_CANDIDATE && !c.getTransportAddress().isIPv6()).findFirst().orElse(null);
        assertNotNull("An IPv4 host candidate is required", local);
        return local;
    }

    /**
     * Starts connectivity establishment with a peer that never answers, so that the agent stays in the Running state.
     */
    private DatagramSocket startWithSilentPeer(LocalCandidate local) throws Exception {
        DatagramSocket peer = new DatagramSocket(0, local.getTransportAddress().getAddress());
        Component component = local.getParentComponent();
        component.addRemoteCandidate(new RemoteCandidate(addressOf(peer), component, CandidateType.HOST_CANDIDATE, "1", 2130706431L, null));
        agent.startConnectivityEstablishment();
        return peer;
    }

    private void triggerCheckFrom(DatagramSocket peer, LocalCandidate local) {
        agent.incomingCheckReceived(addressOf(peer), local.getTransportAddress(), 1845501695L, "remoteufrag", agent.getLocalUfrag(), false);
    }

    private static TransportAddress addressOf(DatagramSocket socket) {
        return new TransportAddress(socket.getLocalAddress(), socket.getLocalPort(), Transport.UDP);
    }

    /**
     * Fails unless the peer receives a check that is not a retransmission of a previous one.
     */
    private static void assertNewCheckReceived(DatagramSocket peer, Set<String> previousChecks) throws Exception {
        long deadline = System.currentTimeMillis() + 2000;
        long remaining;
        while ((remaining = deadline - System.currentTimeMillis()) > 0) {
            String check = receiveBindingRequest(peer, (int) remaining);
            if (check != null && !previousChecks.contains(check)) {
                return;
            }
        }
        throw new AssertionError("No new connectivity check was sent to the peer");
    }

    /**
     * Returns the transaction IDs of all binding requests received within the duration.
     */
    private static Set<String> receiveBindingRequests(DatagramSocket peer, long duration) throws Exception {
        Set<String> checks = new HashSet<>();
        long deadline = System.currentTimeMillis() + duration;
        long remaining;
        while ((remaining = deadline - System.currentTimeMillis()) > 0) {
            String check = receiveBindingRequest(peer, (int) remaining);
            if (check != null) {
                checks.add(check);
            }
        }
        return checks;
    }

    /**
     * Returns the transaction ID of the next binding request or null if there is none within the timeout.
     */
    private static String receiveBindingRequest(DatagramSocket peer, int timeout) throws Exception {
        peer.setSoTimeout(timeout);
        DatagramPacket packet = new DatagramPacket(new byte[1500], 1500);
        try {
            peer.receive(packet);
        } catch (SocketTimeoutException e) {
            return null;
        }
        byte[] data = packet.getData();
        assertEquals(BINDING_REQUEST, (data[0] & 0xff) << 8 | data[1] & 0xff);
        return HexFormat.of().formatHex(data, 8, 20);
    }

    /**
     * A check list that never runs out of ordinary pairs.
     */
    @SuppressWarnings("serial")
    private static class EndlessCheckList extends CheckList {

        private final CandidatePair pair;

        private final AtomicLong selections = new AtomicLong();

        EndlessCheckList(IceMediaStream parentStream, CandidatePair pair) {
            super(parentStream);
            this.pair = pair;
        }

        @Override
        protected CandidatePair getNextOrdinaryPairToCheck() {
            selections.incrementAndGet();
            return pair;
        }

        void awaitSelection() throws InterruptedException {
            for (int i = 0; i < 200 && selections.get() == 0; i++) {
                Thread.sleep(10);
            }
            assertTrue("The pacer never asked for a pair", selections.get() > 0);
        }

        void assertSelectionStops() throws InterruptedException {
            Thread.sleep(200);
            long before = selections.get();
            Thread.sleep(300);
            assertEquals("The pacer is still running", before, selections.get());
        }
    }
}
