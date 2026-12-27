import com.powsybl.contingency.*;
import com.powsybl.iidm.network.*;
import com.powsybl.loadflow.*;
import com.powsybl.na.network.*;
import com.powsybl.openloadflow.sa.*;
import com.powsybl.security.*;
import com.powsybl.security.monitor.*;
import com.powsybl.security.results.*;
import com.powsybl.computation.local.LocalComputationManager;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
public class N9 {
  static class A extends AcSecurityAnalysis {
    final double margin; long pq, free, runs, its;
    A(Network n, List<StateMonitor> m, double margin) { super(n, new com.powsybl.math.matrix.SparseMatrixFactory(), new com.powsybl.na.graph.EvenShiloachGraphDecrementalConnectivityFactory<>(), m, com.powsybl.commons.report.ReportNode.NO_OP); this.margin = margin; }
    void release(LfNetwork network, double margin) {
      for (var bus : network.getBuses()) if (!bus.isDisabled() && bus.getQLimitType().isPresent() && bus.getGeneratorVoltageControl().isPresent()) { pq++;
        var vc = bus.getGeneratorVoltageControl().get(); if (Math.abs(vc.getControlledBus().getV() - vc.getTargetValue()) <= margin) { free++; bus.setGeneratorVoltageControlEnabledAndRecomputeTargetQ(true); bus.setQLimitType(null); } }
    }
    @Override protected PostContingencyResult runPostContingencySimulation(LfNetwork network, com.powsybl.openloadflow.ac.AcLoadFlowContext context, Contingency contingency, LfContingency lfc, LimitViolationManager man, SecurityAnalysisParameters sp, PreContingencyNetworkResult pre, boolean ext, List<com.powsybl.security.limitscaling.LimitScaling> red, double d) {
      runs++;
      if (margin > 0) release(network, margin);
      var r = super.runPostContingencySimulation(network, context, contingency, lfc, man, sp, pre, ext, red, d);
      if (margin < 9 && r.getStatus() != PostContingencyComputationStatus.CONVERGED && margin >= 0) { release(network, 9); network.getBuses().forEach(b -> { b.setV(1); b.setAngle(0); }); r = super.runPostContingencySimulation(network, context, contingency, lfc, man, sp, pre, ext, red, d); }
      return r;
    }
  }
  public static void main(String[] a) throws Exception {
    var o = new Properties(); o.put("iidm.import.cgmes.cgm-with-subnetworks", "false");
    var n = Network.read(Path.of(a[0]), LocalComputationManager.getDefault(), new ImportConfig(), o);
    var lf = new LoadFlowParameters().setDistributedSlack(true); LoadFlow.run(n, lf);
    var c = N1.outages(n); Collections.shuffle(c, new Random(3)); var list = c.subList(0, Math.min(c.size(), Integer.parseInt(a[1])));
    var names = n.getLineStream().map(Identifiable::getId).collect(Collectors.toSet());
    var lp = lf.copy(); lp.setVoltageInitMode(LoadFlowParameters.VoltageInitMode.PREVIOUS_VALUES);
    Map<String, PostContingencyResult> ref = null;
    for (double m : Arrays.stream(a[2].split(",")).mapToDouble(Double::parseDouble).toArray()) {
      var p = new SecurityAnalysisParameters().setLoadFlowParameters(lp); p.addExtension(OpenSecurityAnalysisParameters.class, new OpenSecurityAnalysisParameters().setContingencyPropagation(false));
      var an = new A(n, List.of(new StateMonitor(ContingencyContext.all(), names, Set.of(), Set.of())), m); long t = System.nanoTime();
      var r = an.run(VariantManagerConstants.INITIAL_VARIANT_ID, p, x -> list, LocalComputationManager.getDefault(), List.of(), List.of(), List.of()).join().getResult();
      double time = (System.nanoTime() - t) / 1e9; var res = new HashMap<String, PostContingencyResult>(); r.getPostContingencyResults().forEach(x -> res.put(x.getContingency().getId(), x));
      if (ref == null) ref = res; int same = 0, st = 0, far = 0, viol = 0; double worst = 0;
      for (var e : ref.entrySet()) { var x = e.getValue(); var y = res.get(e.getKey()); if (x.getStatus() != y.getStatus()) { st++; continue; } if (x.getStatus() != PostContingencyComputationStatus.CONVERGED) { same++; continue; }
        var i = new HashMap<String, Double>(); x.getNetworkResult().getBranchResults().forEach(b -> i.put(b.getBranchId(), b.getI1())); double d = 0; for (var b : y.getNetworkResult().getBranchResults()) { var v = i.get(b.getBranchId()); if (v != null && !Double.isNaN(v) && !Double.isNaN(b.getI1())) d = Math.max(d, Math.abs(v - b.getI1())); }
        worst = Math.max(worst, d); if (d < 5) same++; else far++;
        if (!x.getLimitViolationsResult().getLimitViolations().stream().map(v -> v.getSubjectId()).collect(Collectors.toSet()).equals(y.getLimitViolationsResult().getLimitViolations().stream().map(v -> v.getSubjectId()).collect(Collectors.toSet()))) viol++; }
      System.out.printf("CASE margin %s: %.1f s, %d outages, at limit %d, released %d per outage, no solution %d; compared: same %d, other status %d, more than 5 A %d (worst %.0f A), other violated objects %d%n", m, time, an.runs, an.pq / Math.max(1, an.runs), an.free / Math.max(1, an.runs), res.values().stream().filter(x -> x.getStatus() != PostContingencyComputationStatus.CONVERGED).count(), same, st, far, worst, viol);
    }
  }
}
