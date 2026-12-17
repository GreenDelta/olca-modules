package org.openlca.sd.xmile.lca;

import java.util.ArrayList;
import java.util.List;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlAttribute;
import jakarta.xml.bind.annotation.XmlElement;

@XmlAccessorType(XmlAccessType.FIELD)
public class XmiLca {

	public static final String NS = "https://openlca.org/xmile-extensions";
	public static final String PREFIX = "olca";

	@XmlAttribute(name = "regionalized")
	private Boolean regionalized;

	@XmlAttribute(name = "costs")
	private Boolean costs;

	@XmlElement(name = "impactMethod", namespace = XmiLca.NS)
	private XmiEntityRef impactMethod;

	@XmlElement(name = "paramBinding", namespace = XmiLca.NS)
	private List<XmiVarBinding> paramBindings;

	@XmlElement(name = "systemBinding", namespace = XmiLca.NS)
	private List<XmiSystemBinding> systemBindings;

	public boolean isRegionalized() {
		return regionalized != null && regionalized;
	}

	/// The attribute is only written when it is true.
	public void setRegionalized(boolean b) {
		this.regionalized = b ? Boolean.TRUE : null;
	}

	public boolean hasCosts() {
		return costs != null && costs;
	}

	/// The attribute is only written when it is true.
	public void setCosts(boolean b) {
		this.costs = b ? Boolean.TRUE : null;
	}

	public XmiEntityRef impactMethod() {
		return impactMethod;
	}

	public void setImpactMethod(XmiEntityRef impactMethod) {
		this.impactMethod = impactMethod;
	}

	public List<XmiVarBinding> paramBindings() {
		if (paramBindings == null) {
			paramBindings = new ArrayList<>();
		}
		return paramBindings;
	}

	public List<XmiSystemBinding> systemBindings() {
		if (systemBindings == null) {
			systemBindings = new ArrayList<>();
		}
		return systemBindings;
	}
}
