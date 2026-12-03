package com.icesolutions.tools.javadocaudit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every type of the code base by simple name, so the checks can follow superclasses, find overrides,
 * resolve links and tell checked from unchecked exceptions. A supertype is matched by its simple name,
 * unless the file imports a type of that name from elsewhere: then it is outside the code base.
 */
final class Index {
    private final Map<String, List<Decl>> types = new HashMap<>();

    private static final Map<String, Integer> OBJECT_METHODS = Map.of(
            "equals", 1, "hashCode", 0, "toString", 0, "clone", 0, "finalize", 0);

    /** Methods of well-known library types a class may override, by the type's simple name. */
    private static final Map<String, Set<String>> EXTERNAL = new HashMap<>();

    /** Supertypes that add no members worth linking to. */
    private static final Set<String> MARKERS = Set.of("Object", "Serializable", "Cloneable", "RandomAccess", "EventListener");

    /** Superclass of well-known exceptions. */
    private static final Map<String, String> EXCEPTION_PARENT = new HashMap<>();

    static {
        String collection = "size isEmpty contains iterator toArray add remove containsAll addAll removeAll retainAll clear"
                + " get set indexOf lastIndexOf listIterator subList stream forEach removeIf spliterator";
        String map = "size isEmpty containsKey containsValue get put remove putAll clear keySet values entrySet"
                + " getOrDefault putIfAbsent forEach";
        String component = "paint paintComponent paintBorder paintChildren update getPreferredSize getMinimumSize"
                + " getMaximumSize setEnabled setVisible doLayout addNotify removeNotify setBounds setFont"
                + " setBackground setForeground getToolTipText processMouseEvent processKeyEvent updateUI";
        String throwable = "getMessage getLocalizedMessage getCause toString printStackTrace fillInStackTrace";
        String[] table = {
            "Runnable|run", "Thread|run interrupt start", "Callable|call", "Comparable|compareTo",
            "Comparator|compare", "Iterator|hasNext next remove", "ListIterator|hasNext next remove hasPrevious"
                    + " previous nextIndex previousIndex set add",
            "Enumeration|hasMoreElements nextElement", "Iterable|iterator forEach spliterator",
            "Closeable|close", "AutoCloseable|close", "Flushable|flush", "Externalizable|writeExternal readExternal",
            "CharSequence|length charAt subSequence", "Cloneable|", "Serializable|",
            "Collection|" + collection, "List|" + collection, "Set|" + collection, "Queue|" + collection + " offer poll peek element",
            "AbstractCollection|" + collection, "AbstractList|" + collection, "AbstractSet|" + collection,
            "ArrayList|" + collection, "LinkedList|" + collection, "HashSet|" + collection, "Vector|" + collection,
            "Map|" + map, "AbstractMap|" + map, "HashMap|" + map, "Hashtable|" + map, "TreeMap|" + map,
            "LinkedHashMap|" + map + " removeEldestEntry", "Properties|" + map + " getProperty setProperty",
            "Entry|getKey getValue setValue", "Dictionary|size isEmpty keys elements get put remove",
            "InputStream|read close available skip mark reset markSupported",
            "OutputStream|write close flush", "Reader|read close ready skip mark reset markSupported",
            "Writer|write close flush append", "FilterInputStream|read close available skip mark reset markSupported",
            "FilterOutputStream|write close flush",
            "Servlet|init destroy service getServletInfo getServletConfig",
            "GenericServlet|init destroy service getServletInfo getServletConfig log",
            "HttpServlet|init destroy service doGet doPost doPut doDelete doHead doOptions doTrace getServletInfo"
                    + " getLastModified getServletConfig",
            "Filter|init doFilter destroy", "ServletContextListener|contextInitialized contextDestroyed",
            "HttpSessionListener|sessionCreated sessionDestroyed", "HttpSessionBindingListener|valueBound valueUnbound",
            "TagSupport|doStartTag doEndTag doAfterBody release setPageContext setParent",
            "BodyTagSupport|doStartTag doEndTag doAfterBody doInitBody release setBodyContent",
            "SimpleTagSupport|doTag", "ActionListener|actionPerformed", "AbstractAction|actionPerformed",
            "MouseListener|mouseClicked mousePressed mouseReleased mouseEntered mouseExited",
            "MouseAdapter|mouseClicked mousePressed mouseReleased mouseEntered mouseExited mouseDragged mouseMoved mouseWheelMoved",
            "MouseMotionListener|mouseDragged mouseMoved", "MouseMotionAdapter|mouseDragged mouseMoved",
            "KeyListener|keyTyped keyPressed keyReleased", "KeyAdapter|keyTyped keyPressed keyReleased",
            "WindowListener|windowOpened windowClosing windowClosed windowIconified windowDeiconified windowActivated windowDeactivated",
            "WindowAdapter|windowOpened windowClosing windowClosed windowIconified windowDeiconified windowActivated windowDeactivated",
            "FocusListener|focusGained focusLost", "FocusAdapter|focusGained focusLost",
            "ChangeListener|stateChanged", "ItemListener|itemStateChanged", "PropertyChangeListener|propertyChange",
            "ListSelectionListener|valueChanged", "TreeSelectionListener|valueChanged",
            "DocumentListener|insertUpdate removeUpdate changedUpdate", "ComponentAdapter|componentResized componentMoved componentShown componentHidden",
            "TableModel|getRowCount getColumnCount getValueAt setValueAt getColumnName getColumnClass isCellEditable",
            "AbstractTableModel|getRowCount getColumnCount getValueAt setValueAt getColumnName getColumnClass isCellEditable",
            "DefaultTableModel|getRowCount getColumnCount getValueAt setValueAt getColumnName getColumnClass isCellEditable",
            "TableCellRenderer|getTableCellRendererComponent", "DefaultTableCellRenderer|getTableCellRendererComponent " + component,
            "TableCellEditor|getTableCellEditorComponent getCellEditorValue", "AbstractCellEditor|getCellEditorValue stopCellEditing cancelCellEditing",
            "ListCellRenderer|getListCellRendererComponent", "DefaultListCellRenderer|getListCellRendererComponent " + component,
            "TreeCellRenderer|getTreeCellRendererComponent", "DefaultTreeCellRenderer|getTreeCellRendererComponent " + component,
            "ListModel|getSize getElementAt addListDataListener removeListDataListener", "AbstractListModel|getSize getElementAt",
            "Component|" + component, "Container|" + component, "JComponent|" + component, "JPanel|" + component,
            "JFrame|" + component + " dispose processWindowEvent", "JDialog|" + component + " dispose",
            "Applet|init start stop destroy paint getAppletInfo", "JApplet|init start stop destroy paint getAppletInfo",
            "Throwable|" + throwable, "Exception|" + throwable, "RuntimeException|" + throwable, "Error|" + throwable,
            "TimerTask|run cancel", "InvocationHandler|invoke", "ClassLoader|findClass loadClass findResource",
            "DefaultHandler|startElement endElement characters startDocument endDocument warning error fatalError resolveEntity",
            "ContentHandler|startElement endElement characters startDocument endDocument", "ErrorHandler|warning error fatalError",
            "EntityResolver|resolveEntity", "TestCase|setUp tearDown runTest", "InitializingBean|afterPropertiesSet",
            "DisposableBean|destroy", "ApplicationContextAware|setApplicationContext", "BeanNameAware|setBeanName",
            "Action|execute perform", "DispatchAction|execute", "ActionForm|validate reset",
            "SessionBean|ejbActivate ejbPassivate ejbRemove setSessionContext ejbCreate",
            "EntityBean|ejbActivate ejbPassivate ejbRemove ejbLoad ejbStore setEntityContext unsetEntityContext ejbCreate ejbPostCreate",
            "MessageDrivenBean|ejbRemove setMessageDrivenContext ejbCreate", "MessageListener|onMessage",
            "Handler|publish flush close", "Formatter|format", "ThreadLocal|initialValue",
            "Authenticator|getPasswordAuthentication", "X509TrustManager|checkClientTrusted checkServerTrusted getAcceptedIssuers",
            "HostnameVerifier|verify", "Converter|getAsObject getAsString convert", "Validator|validate supports",
            "PhaseListener|afterPhase beforePhase getPhaseId", "HandlerInterceptor|preHandle postHandle afterCompletion",
            "Object|"};
        for (String row : table) {
            int bar = row.indexOf('|');
            Set<String> methods = new HashSet<>(List.of(row.substring(bar + 1).split(" ")));
            methods.remove("");
            EXTERNAL.put(row.substring(0, bar), methods);
        }

        String parents = "Exception:Throwable Error:Throwable RuntimeException:Exception IOException:Exception"
                + " FileNotFoundException:IOException EOFException:IOException UnsupportedEncodingException:IOException"
                + " MalformedURLException:IOException UnknownHostException:IOException SocketException:IOException"
                + " ConnectException:SocketException InterruptedIOException:IOException SocketTimeoutException:InterruptedIOException"
                + " ZipException:IOException CharacterCodingException:IOException ObjectStreamException:IOException"
                + " NotSerializableException:ObjectStreamException InvalidClassException:ObjectStreamException"
                + " RemoteException:IOException FileSystemException:IOException NoSuchFileException:FileSystemException"
                + " AccessDeniedException:FileSystemException InterruptedException:Exception SQLException:Exception"
                + " SQLWarning:SQLException BatchUpdateException:SQLException ReflectiveOperationException:Exception"
                + " ClassNotFoundException:ReflectiveOperationException NoSuchMethodException:ReflectiveOperationException"
                + " NoSuchFieldException:ReflectiveOperationException IllegalAccessException:ReflectiveOperationException"
                + " InstantiationException:ReflectiveOperationException InvocationTargetException:ReflectiveOperationException"
                + " CloneNotSupportedException:Exception ParseException:Exception URISyntaxException:Exception"
                + " TimeoutException:Exception ExecutionException:Exception BrokenBarrierException:Exception"
                + " GeneralSecurityException:Exception NoSuchAlgorithmException:GeneralSecurityException"
                + " KeyException:GeneralSecurityException InvalidKeyException:KeyException CertificateException:GeneralSecurityException"
                + " KeyStoreException:GeneralSecurityException SignatureException:GeneralSecurityException"
                + " BadPaddingException:GeneralSecurityException IllegalBlockSizeException:GeneralSecurityException"
                + " NoSuchPaddingException:GeneralSecurityException InvalidKeySpecException:GeneralSecurityException"
                + " UnrecoverableKeyException:GeneralSecurityException LoginException:GeneralSecurityException"
                + " JAXBException:Exception SAXException:Exception SAXParseException:SAXException"
                + " ParserConfigurationException:Exception TransformerException:Exception"
                + " TransformerConfigurationException:TransformerException XMLStreamException:Exception NamingException:Exception"
                + " NameNotFoundException:NamingException JMSException:Exception ServletException:Exception"
                + " UnavailableException:ServletException JspException:Exception JspTagException:JspException"
                + " MessagingException:Exception CreateException:Exception FinderException:Exception RemoveException:Exception"
                + " ObjectNotFoundException:FinderException BadLocationException:Exception PrinterException:Exception"
                + " AWTException:Exception IntrospectionException:Exception PropertyVetoException:Exception"
                + " DataFormatException:Exception BackingStoreException:Exception ScriptException:Exception"
                + " UnsupportedFlavorException:Exception AlreadyBoundException:Exception NotBoundException:Exception"
                + " SOAPException:Exception HeuristicMixedException:Exception HeuristicRollbackException:Exception"
                + " DatatypeConfigurationException:Exception XPathExpressionException:XPathException XPathException:Exception"
                // unchecked
                + " IllegalArgumentException:RuntimeException IllegalStateException:RuntimeException"
                + " NullPointerException:RuntimeException UnsupportedOperationException:RuntimeException"
                + " IndexOutOfBoundsException:RuntimeException ArrayIndexOutOfBoundsException:IndexOutOfBoundsException"
                + " StringIndexOutOfBoundsException:IndexOutOfBoundsException ClassCastException:RuntimeException"
                + " ArithmeticException:RuntimeException NumberFormatException:IllegalArgumentException"
                + " ConcurrentModificationException:RuntimeException NoSuchElementException:RuntimeException"
                + " SecurityException:RuntimeException ArrayStoreException:RuntimeException NegativeArraySizeException:RuntimeException"
                + " IllegalMonitorStateException:RuntimeException UncheckedIOException:RuntimeException"
                + " DateTimeException:RuntimeException DateTimeParseException:DateTimeException"
                + " UnsupportedTemporalTypeException:DateTimeException MissingResourceException:RuntimeException"
                + " EmptyStackException:RuntimeException InputMismatchException:NoSuchElementException"
                + " CompletionException:RuntimeException CancellationException:IllegalStateException"
                + " RejectedExecutionException:RuntimeException BufferOverflowException:RuntimeException"
                + " BufferUnderflowException:RuntimeException IllegalCharsetNameException:IllegalArgumentException"
                + " UnsupportedCharsetException:IllegalArgumentException PatternSyntaxException:IllegalArgumentException"
                + " IllegalFormatException:IllegalArgumentException UnknownFormatConversionException:IllegalFormatException"
                + " MissingFormatArgumentException:IllegalFormatException EnumConstantNotPresentException:RuntimeException"
                + " TypeNotPresentException:RuntimeException UndeclaredThrowableException:RuntimeException"
                + " IllegalThreadStateException:IllegalArgumentException InvalidParameterException:IllegalArgumentException"
                + " ProviderException:RuntimeException DOMException:RuntimeException WrongMethodTypeException:RuntimeException"
                + " DataAccessException:RuntimeException PersistenceException:RuntimeException HibernateException:RuntimeException"
                + " JDBCException:HibernateException EntityNotFoundException:PersistenceException NoResultException:PersistenceException"
                + " NonUniqueResultException:PersistenceException OptimisticLockException:PersistenceException"
                + " TransactionRequiredException:PersistenceException WebApplicationException:RuntimeException"
                + " ConstraintViolationException:RuntimeException BeansException:RuntimeException EJBException:RuntimeException"
                + " JSONException:RuntimeException AssertionError:Error OutOfMemoryError:Error StackOverflowError:Error"
                + " NoClassDefFoundError:Error ExceptionInInitializerError:Error LinkageError:Error VirtualMachineError:Error"
                + " InternalError:Error UnsatisfiedLinkError:Error AssertionFailedError:Error";
        for (String p : parents.split(" ")) {
            int c = p.indexOf(':');
            EXCEPTION_PARENT.put(p.substring(0, c), p.substring(c + 1));
        }
    }

    Index(List<SourceFile> files) {
        for (SourceFile f : files) {
            for (Decl d : f.decls) {
                if (d.kind.isType() && !d.anonymous && !d.local) types.computeIfAbsent(d.name, k -> new ArrayList<>()).add(d);
            }
        }
        for (SourceFile f : files) {
            for (Decl d : f.decls) {
                if (d.kind == Decl.Kind.METHOD) resolveOverride(d);
            }
        }
    }

    List<Decl> types(String simpleName) {
        return types.getOrDefault(simpleName, List.of());
    }

    boolean isType(String simpleName) {
        return types.containsKey(simpleName);
    }

    /** A supertype name as written in a file. */
    private record Super(String name, SourceFile from) {}

    private static List<Super> supertypes(Decl t) {
        List<Super> out = new ArrayList<>();
        if (t.superclass != null) out.add(new Super(t.superclass, t.file));
        for (String i : t.interfaces) out.add(new Super(i, t.file));
        return out;
    }

    /** The code base's types a supertype name can mean: none when the file imports one from outside. */
    private List<Decl> resolve(Super s) {
        List<Decl> ds = types(s.name());
        String imported = s.from() == null ? null : s.from().imports.get(s.name());
        if (ds.isEmpty() || imported == null) return ds;
        List<Decl> out = new ArrayList<>();
        for (Decl d : ds) {
            if (imported.equals(qualifiedName(d))) out.add(d);
        }
        return out;
    }

    static String qualifiedName(Decl t) {
        StringBuilder sb = new StringBuilder(t.name);
        for (Decl o = t.owner; o != null; o = o.owner) sb.insert(0, o.name + ".");
        if (!t.file.pkg.isEmpty()) sb.insert(0, t.file.pkg + ".");
        return sb.toString();
    }

    /** Sets override to TRUE, FALSE or null (can't tell: a supertype outside the code base). */
    private void resolveOverride(Decl m) {
        if (m.annotations.contains("Override")) {
            m.override = Boolean.TRUE;
            return;
        }
        Decl t = m.owner;
        if (t == null || m.isStatic() || m.modifiers.contains("private")) {
            m.override = Boolean.FALSE;
            return;
        }
        Integer arity = OBJECT_METHODS.get(m.name);
        if (arity != null && arity == m.params.size()) {
            m.override = Boolean.TRUE;
            return;
        }
        Deque<Super> queue = new ArrayDeque<>(supertypes(t));
        Set<Super> seen = new HashSet<>();
        String unknown = null;
        while (!queue.isEmpty()) {
            Super sp = queue.poll();
            if (!seen.add(sp)) continue;
            String s = sp.name();
            List<Decl> ds = resolve(sp);
            if (ds.isEmpty()) {
                Set<String> known = EXTERNAL.get(s);
                if (known != null && known.contains(m.name)) {
                    m.override = Boolean.TRUE;
                    return;
                }
                if (known == null && unknown == null) unknown = s;
                continue;
            }
            for (Decl sup : ds) {
                for (Decl member : sup.members) {
                    if (member.kind == Decl.Kind.METHOD && member.name.equals(m.name) && member.params.size() == m.params.size()) {
                        m.override = Boolean.TRUE;
                        return;
                    }
                }
                queue.addAll(supertypes(sup));
            }
        }
        m.override = unknown == null ? Boolean.FALSE : null;
        m.overrideHint = unknown;
    }

    /** Names of the members of the types, inherited ones included, and whether that list is complete. */
    record Members(Set<String> names, boolean complete) {}

    Members members(List<Decl> start, boolean withOuter) {
        Set<String> names = new HashSet<>(OBJECT_METHODS.keySet());
        names.add("getClass");
        names.add("notify");
        names.add("notifyAll");
        names.add("wait");
        boolean complete = true;
        Deque<Decl> queue = new ArrayDeque<>(start);
        if (withOuter) {
            for (Decl t : start) {
                for (Decl o = t.owner; o != null; o = o.owner) queue.add(o);
            }
        }
        Set<Decl> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            Decl t = queue.poll();
            if (!seen.add(t)) continue;
            for (Decl m : t.members) names.add(m.name);
            names.addAll(t.recordComponents);
            if (t.kind == Decl.Kind.ENUM) {
                names.addAll(List.of("values", "valueOf", "name", "ordinal", "compareTo", "getDeclaringClass", "describeConstable"));
            }
            if (t.kind == Decl.Kind.ANNOTATION) names.add("annotationType");
            for (Super s : supertypes(t)) {
                List<Decl> ds = resolve(s);
                if (ds.isEmpty()) {
                    if (!MARKERS.contains(s.name())) complete = false;
                } else {
                    queue.addAll(ds);
                }
            }
        }
        return new Members(names, complete);
    }

    private String exceptionParent(String name) {
        for (Decl d : types(name)) {
            if (d.kind == Decl.Kind.CLASS && d.superclass != null) return d.superclass;
        }
        return EXCEPTION_PARENT.get(name);
    }

    /** TRUE for RuntimeException and Error and their subclasses, FALSE for checked exceptions, null when unknown. */
    Boolean isUnchecked(String name) {
        String x = name;
        for (int i = 0; i < 30 && x != null; i++) {
            if (x.equals("RuntimeException") || x.equals("Error")) return Boolean.TRUE;
            if (x.equals("Exception") || x.equals("Throwable")) return Boolean.FALSE;
            x = exceptionParent(x);
        }
        return null;
    }

    /** a is b or a subclass of b, as far as the index knows. */
    boolean isSubclass(String a, String b) {
        String x = a;
        for (int i = 0; i < 30 && x != null; i++) {
            if (x.equals(b)) return true;
            x = exceptionParent(x);
        }
        return false;
    }

    /** The type and every supertype of it the code base has, by name. */
    Set<String> supertypeNames(Decl t) {
        Set<String> out = new HashSet<>();
        Set<Super> seen = new HashSet<>();
        Deque<Super> queue = new ArrayDeque<>(supertypes(t));
        while (!queue.isEmpty()) {
            Super s = queue.poll();
            if (!seen.add(s)) continue;
            out.add(s.name());
            for (Decl d : resolve(s)) queue.addAll(supertypes(d));
        }
        return out;
    }
}
