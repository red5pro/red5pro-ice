/* See LICENSE.md for license information */
package com.red5pro.ice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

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
            String ordinaryCheck = receiveBindingRequest(peer, 2000);
            assertNotNull("No ordinary check was sent", ordinaryCheck);
            Thread.sleep(AFTER_CHECK_WINDOW);
            triggerCheckFrom(peer, local);
            assertNewCheckReceived(peer, ordinaryCheck);
        }
    }

    @Test
    public void testNominationAfterWindowIsSent() throws Exception {
        LocalCandidate local = createUdpCandidate();
        try (DatagramSocket peer = startWithSilentPeer(local)) {
            String ordinaryCheck = receiveBindingRequest(peer, 2000);
            assertNotNull("No ordinary check was sent", ordinaryCheck);
            Thread.sleep(AFTER_CHECK_WINDOW);
            agent.nominate(agent.findCandidatePair(local.getTransportAddress(), addressOf(peer)));
            assertNewCheckReceived(peer, ordinaryCheck);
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
        Component component = agent.createComponent(stream, Transport.TCP, 52000, 52000, 52100);
        TransportAddress address = new TransportAddress(InetAddress.getByName("198.51.100.1"), remotePort, Transport.TCP);
        RemoteCandidate remote = new RemoteCandidate(address, component, CandidateType.HOST_CANDIDATE, "1", 1518280447L, null);
        remote.setTcpType(remoteTcpType);
        return agent.createCandidatePair(component.getLocalCandidates().get(0), remote);
    }

    private LocalCandidate createUdpCandidate() throws Exception {
        Component component = agent.createComponent(stream, Transport.UDP, 52200, 52200, 52300);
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
     * Fails unless the peer receives a check that is not a retransmission of the previous one.
     */
    private static void assertNewCheckReceived(DatagramSocket peer, String previousCheck) throws Exception {
        long deadline = System.currentTimeMillis() + 2000;
        long remaining;
        while ((remaining = deadline - System.currentTimeMillis()) > 0) {
            String check = receiveBindingRequest(peer, (int) remaining);
            if (check != null && !check.equals(previousCheck)) {
                return;
            }
        }
        throw new AssertionError("No new connectivity check was sent to the peer");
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
